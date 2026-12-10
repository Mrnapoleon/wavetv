package com.wavetv.iptv.dvr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.wavetv.iptv.MainActivity
import com.wavetv.iptv.R
import com.wavetv.iptv.WaveTvApplication
import com.wavetv.iptv.data.local.RecordingEntity
import com.wavetv.iptv.drive.GoogleDriveResumableUploader
import com.wavetv.iptv.network.StreamMirrorResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.LinkedHashSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordingJob: Job? = null
    private val stopRequested = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested.set(true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val recordingId = intent.getLongExtra(EXTRA_RECORDING_ID, -1L)
                if (recordingId <= 0L) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (recordingJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                stopRequested.set(false)
                try {
                    startForegroundSafe("Preparing Cloud DVR recording...")
                } catch (e: Exception) {
                    // Android 12+ background-start limits or the Android 15 dataSync daily budget
                    val reason = e.message ?: e.javaClass.simpleName
                    serviceScope.launch {
                        runCatching {
                            val container = (applicationContext as WaveTvApplication).container
                            container.database.recordingDao()
                                .markFailed(recordingId, "Could not start recorder: $reason", System.currentTimeMillis())
                            container.dvrManager.postMessage("Recording could not start: $reason")
                        }
                        stopSelf()
                    }
                    return START_NOT_STICKY
                }
                recordingJob = serviceScope.launch {
                    runRecording(recordingId)
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun startForegroundSafe(statusText: String) {
        val notification = buildNotification(statusText)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun updateNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RecordingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WaveTV Cloud DVR")
            .setContentText(statusText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WaveTV Cloud DVR",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private suspend fun runRecording(recordingId: Long) {
        val container = (applicationContext as WaveTvApplication).container
        val recordingDao = container.database.recordingDao()
        val dvrManager = container.dvrManager
        val uploader = container.googleDriveResumableUploader
        val driveClient = container.googleDriveClient

        val rawEntity = recordingDao.getById(recordingId) ?: return
        val entity = rawEntity.copy(
            streamUrl = container.iptvRepository.resolveStreamUrlForRecording(rawEntity.streamUrl)
        )
        val startedAtMs = System.currentTimeMillis()
        recordingDao.updateProgress(recordingId, DvrManager.STATUS_RECORDING, 0L, startedAtMs)

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WaveTV:DvrWakeLock")
        val wakeLockMs = (entity.scheduledEndMs - startedAtMs).coerceIn(10 * 60_000L, 12 * 3600_000L) + 10 * 60_000L
        wakeLock.acquire(wakeLockMs)

        // Single-connection IPTV accounts: free the player's stream before the recorder connects.
        // Also guarantees the PlayerController is first created on the main thread.
        runCatching {
            withContext(Dispatchers.Main) {
                val pc = container.playerController
                if (StreamMirrorResolver.isKnownMirrorUrl(entity.streamUrl) && !pc.uiState.value.isDvrPlayback) {
                    pc.stopPlayback()
                }
            }
        }

        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "WaveTV:DvrWifiLock")
        wifiLock.acquire()

        var session: GoogleDriveResumableUploader.DriveUploadSession? = null
        var streamClient: OkHttpClient? = null
        try {
            updateNotification("Recording: ${entity.programTitle} → Google Drive")
            dvrManager.updateActiveStatus(
                ActiveRecordingStatus(
                    recordingId = recordingId,
                    channelId = entity.channelId,
                    channelName = entity.channelName,
                    programTitle = entity.programTitle,
                    startedAtMs = startedAtMs,
                    scheduledEndMs = entity.scheduledEndMs,
                    bytesRecorded = 0L,
                    bytesUploaded = 0L
                )
            )

            runCatching { dvrManager.enforceRetentionLimit() }

            session = uploader.openSession(
                cacheDir = cacheDir,
                channelName = entity.channelName,
                programTitle = entity.programTitle,
                description = "${entity.channelName}: ${entity.programTitle}\n${entity.programDescription}".trim(),
                startMs = startedAtMs,
                isPlaybackActive = {
                    val s = container.playerController.uiState.value
                    s.isPlaying || s.isBuffering
                }
            )

            val dedicatedStreamClient = OkHttpClient.Builder()
                .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            streamClient = dedicatedStreamClient

            val isHls = entity.streamUrl.lowercase().contains(".m3u8")
            if (isHls) {
                streamHlsToDrive(dedicatedStreamClient, entity, startedAtMs, session, dvrManager, recordingDao)
            } else {
                streamRawTsToDrive(dedicatedStreamClient, entity, startedAtMs, session, dvrManager, recordingDao)
            }

            dvrManager.updateActiveStatus(
                ActiveRecordingStatus(
                    recordingId = recordingId,
                    channelId = entity.channelId,
                    channelName = entity.channelName,
                    programTitle = entity.programTitle,
                    startedAtMs = startedAtMs,
                    scheduledEndMs = entity.scheduledEndMs,
                    bytesRecorded = session.totalRecordedBytes,
                    bytesUploaded = session.uploadedBytes,
                    isFinalizing = true
                )
            )
            recordingDao.updateProgress(recordingId, DvrManager.STATUS_UPLOADING, session.totalRecordedBytes, startedAtMs)
            updateNotification("Finalizing ${entity.programTitle} on Google Drive...")

            val finishRes = session.finish()
            val endedAtMs = System.currentTimeMillis()
            if (finishRes.isSuccess) {
                val uploaded = finishRes.getOrThrow()
                val durationSec = ((endedAtMs - startedAtMs) / 1000L).coerceAtLeast(1L)
                driveClient.updateFileDuration(uploaded.fileId, durationSec)
                recordingDao.markCompleted(
                    id = recordingId,
                    driveFileId = uploaded.fileId,
                    driveFileName = uploaded.fileName,
                    bytesRecorded = uploaded.totalBytes,
                    actualEndMs = endedAtMs
                )
                val pruned = runCatching {
                    dvrManager.enforceRetentionLimit(
                        protectedFileIds = setOf(uploaded.fileId),
                        newestFileId = uploaded.fileId,
                        newestDurationSec = durationSec
                    )
                }.getOrDefault(0)
                val maxHours = container.preferencesRepository.settings.value.dvrMaxRetentionHours
                val pruneNote = if (pruned > 0 && maxHours > 0) {
                    " (removed $pruned older to stay within ${maxHours}h cap)"
                } else ""
                dvrManager.postMessage("Saved '${entity.programTitle}' (${formatMb(uploaded.totalBytes)}) to Google Drive$pruneNote")
                dvrManager.refreshDriveRecordings()
            } else {
                val err = finishRes.exceptionOrNull()?.message ?: "Drive upload failed"
                recordingDao.markFailed(recordingId, err, endedAtMs)
                dvrManager.postMessage("Recording upload failed: $err")
            }
        } catch (e: Exception) {
            session?.abort()
            val msg = e.message ?: "Recording failed"
            recordingDao.markFailed(recordingId, msg, System.currentTimeMillis())
            dvrManager.postMessage("Recording error: $msg")
        } finally {
            runCatching { streamClient?.dispatcher?.cancelAll() }
            runCatching { streamClient?.connectionPool?.evictAll() }
            dvrManager.updateActiveStatus(null)
            if (wifiLock.isHeld) wifiLock.release()
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    private suspend fun streamRawTsToDrive(
        client: OkHttpClient,
        entity: RecordingEntity,
        startedAtMs: Long,
        session: GoogleDriveResumableUploader.DriveUploadSession,
        dvrManager: DvrManager,
        recordingDao: com.wavetv.iptv.data.local.RecordingDao
    ) {
        val candidateUrls = StreamMirrorResolver.buildCandidateUrls(entity.streamUrl)
        val buf = ByteArray(64 * 1024)
        var reconnects = 0
        var mirrorIndex = 0
        var lastUiUpdate = 0L
        var lastDbUpdate = 0L

        while (!stopRequested.get() && System.currentTimeMillis() < entity.scheduledEndMs && serviceScope.isActive) {
            val activeUrl = candidateUrls[mirrorIndex % candidateUrls.size]
            try {
                val req = Request.Builder()
                    .url(activeUrl)
                    .header("User-Agent", entity.userAgent)
                    .header("Connection", "close")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} from stream")
                    }
                    val input = resp.body?.byteStream() ?: throw IOException("Empty stream body")
                    val connectedAtMs = System.currentTimeMillis()

                    while (!stopRequested.get() && System.currentTimeMillis() < entity.scheduledEndMs) {
                        val read = input.read(buf)
                        if (read < 0) break
                        if (read > 0) {
                            session.write(buf, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 1000L) {
                                lastUiUpdate = now
                                dvrManager.updateActiveStatus(
                                    ActiveRecordingStatus(
                                        recordingId = entity.id,
                                        channelId = entity.channelId,
                                        channelName = entity.channelName,
                                        programTitle = entity.programTitle,
                                        startedAtMs = startedAtMs,
                                        scheduledEndMs = entity.scheduledEndMs,
                                        bytesRecorded = session.totalRecordedBytes,
                                        bytesUploaded = session.uploadedBytes
                                    )
                                )
                            }
                            if (now - lastDbUpdate >= 5000L) {
                                lastDbUpdate = now
                                recordingDao.updateProgress(
                                    entity.id,
                                    DvrManager.STATUS_RECORDING,
                                    session.totalRecordedBytes,
                                    startedAtMs
                                )
                            }
                        }
                    }
                    // Only treat the connection as healthy after sustained data, so a provider that
                    // answers 200 then closes (e.g. max_connections kick) is not hammered in a loop.
                    if (System.currentTimeMillis() - connectedAtMs >= HEALTHY_CONNECTION_MS) {
                        reconnects = 0
                    }
                }
                if (stopRequested.get() || System.currentTimeMillis() >= entity.scheduledEndMs) break
                // Stream ended (EOF) without an exception: back off before reconnecting
                reconnects++
                if (reconnects > 8) {
                    if (session.totalRecordedBytes > 0L) break else throw IOException("Stream keeps closing immediately")
                }
                delay(2000L * reconnects.coerceAtMost(8))
            } catch (e: IOException) {
                if (stopRequested.get() || System.currentTimeMillis() >= entity.scheduledEndMs) break
                mirrorIndex++
                reconnects++
                if (reconnects > 8) {
                    if (session.totalRecordedBytes > 0L) break else throw e
                }
                delay(2000L * reconnects.coerceAtMost(4))
            }
        }
    }

    private suspend fun streamHlsToDrive(
        client: OkHttpClient,
        entity: RecordingEntity,
        startedAtMs: Long,
        session: GoogleDriveResumableUploader.DriveUploadSession,
        dvrManager: DvrManager,
        recordingDao: com.wavetv.iptv.data.local.RecordingDao
    ) {
        val seenSegments = LinkedHashSet<String>()
        val buf = ByteArray(64 * 1024)
        var mediaPlaylistUrl = resolveHighestBandwidthMediaPlaylist(client, entity.streamUrl, entity.userAgent)
        var failures = 0

        while (!stopRequested.get() && System.currentTimeMillis() < entity.scheduledEndMs && serviceScope.isActive) {
            try {
                val playlistText = fetchText(client, mediaPlaylistUrl, entity.userAgent)
                if (playlistText.contains("#EXT-X-STREAM-INF")) {
                    mediaPlaylistUrl = pickVariantFromMaster(mediaPlaylistUrl, playlistText)
                    continue
                }
                failures = 0
                val segments = extractMediaSegments(mediaPlaylistUrl, playlistText)
                var downloadedAny = false
                for (segUrl in segments) {
                    if (stopRequested.get() || System.currentTimeMillis() >= entity.scheduledEndMs) break
                    if (!seenSegments.add(segUrl)) continue
                    if (seenSegments.size > 500) {
                        val first = seenSegments.iterator().next()
                        seenSegments.remove(first)
                    }
                    val req = Request.Builder().url(segUrl).header("User-Agent", entity.userAgent).build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val input = resp.body?.byteStream() ?: return@use
                            while (!stopRequested.get() && System.currentTimeMillis() < entity.scheduledEndMs) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                session.write(buf, 0, r)
                            }
                            downloadedAny = true
                        }
                    }
                    dvrManager.updateActiveStatus(
                        ActiveRecordingStatus(
                            recordingId = entity.id,
                            channelId = entity.channelId,
                            channelName = entity.channelName,
                            programTitle = entity.programTitle,
                            startedAtMs = startedAtMs,
                            scheduledEndMs = entity.scheduledEndMs,
                            bytesRecorded = session.totalRecordedBytes,
                            bytesUploaded = session.uploadedBytes
                        )
                    )
                    recordingDao.updateProgress(
                        entity.id,
                        DvrManager.STATUS_RECORDING,
                        session.totalRecordedBytes,
                        startedAtMs
                    )
                }
                delay(if (downloadedAny) 2000L else 3500L)
            } catch (e: Exception) {
                if (stopRequested.get() || System.currentTimeMillis() >= entity.scheduledEndMs) break
                failures++
                if (failures > 8) {
                    if (session.totalRecordedBytes > 0L) break else throw e
                }
                delay(2500L)
            }
        }
    }

    private fun resolveHighestBandwidthMediaPlaylist(client: OkHttpClient, url: String, ua: String): String {
        val text = fetchText(client, url, ua)
        return if (text.contains("#EXT-X-STREAM-INF")) pickVariantFromMaster(url, text) else url
    }

    private fun pickVariantFromMaster(baseUrl: String, masterText: String): String {
        var bestBw = -1L
        var bestUri = baseUrl
        var pendingBw = 0L
        val base = URI(baseUrl)
        for (raw in masterText.lines()) {
            val l = raw.trim()
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                val m = Regex("BANDWIDTH=(\\d+)").find(l)
                pendingBw = m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            } else if (l.isNotEmpty() && !l.startsWith("#")) {
                if (pendingBw >= bestBw) {
                    bestBw = pendingBw
                    bestUri = base.resolve(l).toString()
                }
                pendingBw = 0L
            }
        }
        return bestUri
    }

    private fun extractMediaSegments(playlistUrl: String, text: String): List<String> {
        val base = URI(playlistUrl)
        val out = ArrayList<String>()
        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.isNotEmpty() && !l.startsWith("#")) {
                out.add(base.resolve(l).toString())
            }
        }
        return out
    }

    private fun fetchText(client: OkHttpClient, url: String, ua: String): String {
        val req = Request.Builder().url(url).header("User-Agent", ua).build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching HLS playlist")
            resp.body?.string().orEmpty()
        }
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0) else String.format("%.1f MB", mb)
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int) {
        // Android 14: dataSync foreground service time limit reached
        stopRequested.set(true)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+: 6h/24h dataSync budget exhausted — stop promptly so the recording is
        // finalized instead of the system crashing the app with ForegroundServiceDidNotStopInTimeException
        stopRequested.set(true)
    }

    override fun onDestroy() {
        stopRequested.set(true)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.wavetv.iptv.dvr.ACTION_START"
        const val ACTION_STOP = "com.wavetv.iptv.dvr.ACTION_STOP"
        const val EXTRA_RECORDING_ID = "recording_id"
        private const val CHANNEL_ID = "wavetv_dvr"
        private const val NOTIFICATION_ID = 9401
        private const val HEALTHY_CONNECTION_MS = 10_000L
    }
}
