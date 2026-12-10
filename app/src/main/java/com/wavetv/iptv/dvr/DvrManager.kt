package com.wavetv.iptv.dvr

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.wavetv.iptv.data.local.ChannelEntity
import com.wavetv.iptv.data.local.PlaylistDao
import com.wavetv.iptv.data.local.PreferencesRepository
import com.wavetv.iptv.data.local.RecordingDao
import com.wavetv.iptv.data.local.RecordingEntity
import com.wavetv.iptv.data.repository.IptvRepository
import com.wavetv.iptv.drive.DriveAuthRepository
import com.wavetv.iptv.drive.DriveRecordingItem
import com.wavetv.iptv.drive.GoogleDriveClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ActiveRecordingStatus(
    val recordingId: Long,
    val channelId: Long,
    val channelName: String,
    val programTitle: String,
    val startedAtMs: Long,
    val scheduledEndMs: Long,
    val bytesRecorded: Long,
    val bytesUploaded: Long,
    val isFinalizing: Boolean = false,
    val supportsLiveRelay: Boolean = false
) {
    /** Matches by channel ID or case-insensitive channel name across web/TV/phone clients. */
    fun matchesChannel(channel: ChannelEntity): Boolean {
        if (channelId > 0L && channelId == channel.id) return true
        val recName = channelName.trim()
        val chName = channel.name.trim()
        return recName.isNotEmpty() && recName.equals(chName, ignoreCase = true)
    }
}

class DvrManager(
    private val context: Context,
    private val recordingDao: RecordingDao,
    private val playlistDao: PlaylistDao,
    private val preferencesRepository: PreferencesRepository,
    private val driveAuthRepository: DriveAuthRepository,
    private val googleDriveClient: GoogleDriveClient,
    private val localDvrClient: LocalDvrClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var localPollJob: Job? = null

    private val _activeRecording = MutableStateFlow<ActiveRecordingStatus?>(null)
    val activeRecording: StateFlow<ActiveRecordingStatus?> = _activeRecording.asStateFlow()

    private val _driveRecordings = MutableStateFlow<List<DriveRecordingItem>>(emptyList())
    val driveRecordings: StateFlow<List<DriveRecordingItem>> = _driveRecordings.asStateFlow()

    private val _serverScheduledRecordings = MutableStateFlow<List<RecordingEntity>>(emptyList())

    private val _isLoadingDriveRecordings = MutableStateFlow(false)
    val isLoadingDriveRecordings: StateFlow<Boolean> = _isLoadingDriveRecordings.asStateFlow()

    private val _dvrMessage = MutableStateFlow<String?>(null)
    val dvrMessage: StateFlow<String?> = _dvrMessage.asStateFlow()

    val scheduledRecordings: Flow<List<RecordingEntity>> = combine(
        recordingDao.observeScheduled(),
        _serverScheduledRecordings,
        preferencesRepository.settings
    ) { localSched, serverSched, settings ->
        if (settings.localDvrServerUrl.isNotBlank()) serverSched else localSched
    }
    val localRecordingHistory: Flow<List<RecordingEntity>> = recordingDao.observeAll()

    fun localDvrBaseUrl(): String = preferencesRepository.settings.value.localDvrServerUrl.trim().trimEnd('/')

    fun isLocalDvrEnabled(): Boolean = localDvrBaseUrl().isNotBlank()

    fun buildLocalStreamUrl(fileId: String): String = localDvrClient.buildStreamUrl(localDvrBaseUrl(), fileId)

    fun buildLocalLiveUrl(recordingId: Long): String =
        localDvrClient.buildLiveUrl(localDvrBaseUrl(), recordingId.toString())

    suspend fun startInstantRecording(
        channel: ChannelEntity,
        programTitle: String,
        programDescription: String,
        durationMinutes: Int
    ): Result<LocalDvrStartResult> = withContext(Dispatchers.IO) {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            val playlistUa = playlistDao.getById(channel.playlistId)?.userAgent.orEmpty()
            val effectiveUa = channel.userAgentOverride.ifBlank {
                playlistUa.ifBlank { IptvRepository.DEFAULT_USER_AGENT }
            }
            val res = localDvrClient.startRecording(
                baseUrl = localBase,
                channel = channel,
                programTitle = programTitle,
                programDescription = programDescription,
                userAgent = effectiveUa,
                durationMinutes = durationMinutes,
                maxRetentionHours = preferencesRepository.settings.value.dvrMaxRetentionHours
            )
            if (res.isSuccess) {
                refreshLocalStatusInternal(localBase)
                startLocalPolling()
            }
            return@withContext res
        }

        if (!driveAuthRepository.state.value.isConnected) {
            return@withContext Result.failure(
                IllegalStateException("Connect Google Drive in Settings / Phone QR first")
            )
        }
        if (_activeRecording.value != null) {
            return@withContext Result.failure(
                IllegalStateException("A recording is already in progress. Stop it before starting another.")
            )
        }

        val now = System.currentTimeMillis()
        val durationMs = durationMinutes.coerceIn(5, 240) * 60_000L
        val playlistUa = playlistDao.getById(channel.playlistId)?.userAgent.orEmpty()
        val effectiveUa = channel.userAgentOverride.ifBlank {
            playlistUa.ifBlank { IptvRepository.DEFAULT_USER_AGENT }
        }

        val entity = RecordingEntity(
            channelId = channel.id,
            channelName = channel.name,
            channelLogoUrl = channel.logoUrl,
            streamUrl = channel.streamUrl,
            userAgent = effectiveUa,
            programTitle = programTitle.ifBlank { channel.name },
            programDescription = programDescription,
            scheduledStartMs = now,
            scheduledEndMs = now + durationMs,
            actualStartMs = now,
            status = STATUS_RECORDING
        )
        val id = recordingDao.insert(entity)
        launchRecordingService(id)
        Result.success(LocalDvrStartResult(recordingId = id, supportsLiveRelay = false))
    }

    suspend fun scheduleRecording(
        channel: ChannelEntity,
        programTitle: String,
        programDescription: String,
        startMs: Long,
        endMs: Long
    ): Result<Long> = withContext(Dispatchers.IO) {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            val playlistUa = playlistDao.getById(channel.playlistId)?.userAgent.orEmpty()
            val effectiveUa = channel.userAgentOverride.ifBlank {
                playlistUa.ifBlank { IptvRepository.DEFAULT_USER_AGENT }
            }
            val res = localDvrClient.scheduleRecording(
                baseUrl = localBase,
                channel = channel,
                programTitle = programTitle,
                programDescription = programDescription,
                userAgent = effectiveUa,
                startMs = startMs,
                endMs = endMs,
                maxRetentionHours = preferencesRepository.settings.value.dvrMaxRetentionHours
            )
            if (res.isSuccess) {
                refreshLocalStatusInternal(localBase)
                startLocalPolling()
                _dvrMessage.value = "Scheduled '$programTitle' on ${channel.name}"
            }
            return@withContext res
        }

        if (!driveAuthRepository.state.value.isConnected) {
            return@withContext Result.failure(
                IllegalStateException("Connect Google Drive in Settings / Phone QR first")
            )
        }
        val now = System.currentTimeMillis()
        if (endMs <= now) {
            return@withContext Result.failure(IllegalArgumentException("Show has already ended"))
        }

        val playlistUa = playlistDao.getById(channel.playlistId)?.userAgent.orEmpty()
        val effectiveUa = channel.userAgentOverride.ifBlank {
            playlistUa.ifBlank { IptvRepository.DEFAULT_USER_AGENT }
        }
        val paddedEndMs = endMs + 120_000L // 2-minute post-show padding

        val entity = RecordingEntity(
            channelId = channel.id,
            channelName = channel.name,
            channelLogoUrl = channel.logoUrl,
            streamUrl = channel.streamUrl,
            userAgent = effectiveUa,
            programTitle = programTitle.ifBlank { channel.name },
            programDescription = programDescription,
            scheduledStartMs = startMs,
            scheduledEndMs = paddedEndMs,
            status = STATUS_SCHEDULED
        )
        val id = recordingDao.insert(entity)

        if (startMs <= now + 15_000L) {
            launchRecordingService(id)
        } else {
            scheduleAlarm(id, startMs)
        }
        _dvrMessage.value = "Scheduled '$programTitle' on ${channel.name}"
        Result.success(id)
    }

    fun stopActiveRecording() {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            val activeId = _activeRecording.value?.recordingId ?: 0L
            scope.launch {
                localDvrClient.stopRecording(localBase, activeId)
                delay(600L)
                refreshLocalStatusInternal(localBase)
            }
            return
        }
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_STOP
        }
        runCatching { context.startService(intent) }
    }

    suspend fun cancelScheduledRecording(recordingId: Long) = withContext(Dispatchers.IO) {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            localDvrClient.deleteRecording(localBase, recordingId.toString())
            refreshLocalStatusInternal(localBase)
            return@withContext
        }
        cancelAlarm(recordingId)
        recordingDao.deleteById(recordingId)
    }

    suspend fun checkDueScheduledRecordings() = withContext(Dispatchers.IO) {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            refreshLocalStatusInternal(localBase)
            if (_activeRecording.value != null) {
                startLocalPolling()
            }
            return@withContext
        }
        if (_activeRecording.value != null) return@withContext
        if (!driveAuthRepository.state.value.isConnected) return@withContext
        val now = System.currentTimeMillis()
        val due = recordingDao.getDueScheduled(now)
        val next = due.firstOrNull { it.scheduledEndMs > now + 30_000L }
        if (next != null) {
            launchRecordingService(next.id)
        }
        // Clean up expired unstarted schedules older than 1 hour
        for (item in due) {
            if (item.scheduledEndMs <= now) {
                recordingDao.markFailed(item.id, "Missed scheduled start window", now)
            }
        }
    }

    fun launchRecordingService(recordingId: Long) {
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra(RecordingService.EXTRA_RECORDING_ID, recordingId)
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            _dvrMessage.value = "Recording could not start: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun refreshDriveRecordings() {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            scope.launch {
                _isLoadingDriveRecordings.value = true
                val res = refreshLocalStatusInternal(localBase)
                res.onFailure { err ->
                    _dvrMessage.value = err.message ?: "Failed to reach Home Server DVR"
                }
                if (_activeRecording.value != null) {
                    startLocalPolling()
                }
                _isLoadingDriveRecordings.value = false
            }
            return
        }
        if (!driveAuthRepository.state.value.isConnected) {
            _driveRecordings.value = emptyList()
            return
        }
        scope.launch {
            _isLoadingDriveRecordings.value = true
            val res = googleDriveClient.listRecordings()
            res.onSuccess { list ->
                _driveRecordings.value = list
            }.onFailure { err ->
                _dvrMessage.value = err.message ?: "Failed to load Google Drive recordings"
            }
            _isLoadingDriveRecordings.value = false
        }
    }

    suspend fun deleteDriveRecording(driveFileId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val localBase = localDvrBaseUrl()
        if (localBase.isNotEmpty()) {
            val res = localDvrClient.deleteRecording(localBase, driveFileId)
            if (res.isSuccess) {
                _driveRecordings.value = _driveRecordings.value.filterNot { it.fileId == driveFileId }
            } else {
                _dvrMessage.value = res.exceptionOrNull()?.message ?: "Failed to delete recording"
            }
            return@withContext res
        }
        val res = googleDriveClient.deleteFile(driveFileId)
        if (res.isSuccess) {
            recordingDao.deleteByDriveFileId(driveFileId)
            _driveRecordings.value = _driveRecordings.value.filterNot { it.fileId == driveFileId }
        } else {
            _dvrMessage.value = res.exceptionOrNull()?.message ?: "Failed to delete recording"
        }
        res
    }

    private suspend fun refreshLocalStatusInternal(baseUrl: String): Result<LocalDvrStatus> {
        val res = localDvrClient.fetchStatus(baseUrl)
        res.onSuccess { status ->
            _activeRecording.value = status.active
            _serverScheduledRecordings.value = status.scheduled
            _driveRecordings.value = status.recordings
        }
        return res
    }

    private fun startLocalPolling() {
        if (localPollJob?.isActive == true) return
        localPollJob = scope.launch {
            while (isLocalDvrEnabled()) {
                delay(3000L)
                val base = localDvrBaseUrl()
                if (base.isEmpty()) break
                refreshLocalStatusInternal(base)
                if (_activeRecording.value == null && _serverScheduledRecordings.value.isEmpty()) {
                    break
                }
            }
        }
    }

    suspend fun enforceRetentionLimit(
        protectedFileIds: Set<String> = emptySet(),
        newestFileId: String? = null,
        newestDurationSec: Long = 0L
    ): Int = withContext(Dispatchers.IO) {
        val maxHours = preferencesRepository.settings.value.dvrMaxRetentionHours
        if (maxHours <= 0 || !driveAuthRepository.state.value.isConnected) return@withContext 0

        val current = googleDriveClient.listRecordings().getOrElse { return@withContext 0 }
        var reserveSec = 0L
        val adjusted = if (newestFileId != null && newestDurationSec > 0L) {
            val found = current.any { it.fileId == newestFileId }
            if (found) {
                current.map {
                    if (it.fileId == newestFileId && it.durationSec <= 0L) {
                        it.copy(durationSec = newestDurationSec)
                    } else it
                }
            } else {
                reserveSec = newestDurationSec
                current
            }
        } else {
            current
        }

        val toDelete = DvrRetentionPolicy.selectOldestToDelete(
            recordings = adjusted,
            maxRetentionHours = maxHours,
            reserveSec = reserveSec,
            protectedFileIds = protectedFileIds
        )
        if (toDelete.isEmpty()) return@withContext 0

        val deletedIds = HashSet<String>()
        for (item in toDelete) {
            if (googleDriveClient.deleteFile(item.fileId).isSuccess) {
                recordingDao.deleteByDriveFileId(item.fileId)
                deletedIds.add(item.fileId)
            }
        }
        if (deletedIds.isNotEmpty()) {
            _driveRecordings.value = current.filterNot { it.fileId in deletedIds }
        }
        deletedIds.size
    }

    suspend fun getAccessTokenForPlayback(): Result<String> = withContext(Dispatchers.IO) {
        runCatching { googleDriveClient.getValidAccessToken() }
    }

    internal fun updateActiveStatus(status: ActiveRecordingStatus?) {
        _activeRecording.value = status
    }

    internal fun postMessage(msg: String?) {
        _dvrMessage.value = msg
    }

    fun clearMessage() {
        _dvrMessage.value = null
    }

    private fun scheduleAlarm(recordingId: Long, triggerAtMs: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildAlarmPendingIntent(recordingId)
        runCatching {
            val canExact = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
                alarmManager.canScheduleExactAlarms()
            if (canExact) {
                // Exact while-idle alarms fire on time and are exempt from background FGS-start limits
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        }
    }

    /** Re-arms alarms for all pending schedules (alarms are cleared on reboot / app update). */
    suspend fun rescheduleAllAlarms() = withContext(Dispatchers.IO) {
        if (localDvrBaseUrl().isNotEmpty()) return@withContext
        val now = System.currentTimeMillis()
        for (rec in recordingDao.getAllScheduled()) {
            if (rec.scheduledEndMs <= now) {
                recordingDao.markFailed(rec.id, "Missed scheduled start window", now)
            } else {
                scheduleAlarm(rec.id, rec.scheduledStartMs.coerceAtLeast(now + 5_000L))
            }
        }
    }

    /** Marks RECORDING/UPLOADING rows left behind by a killed process as failed. */
    suspend fun reconcileStaleRecordings() = withContext(Dispatchers.IO) {
        if (localDvrBaseUrl().isNotEmpty()) return@withContext
        if (_activeRecording.value != null) return@withContext
        val now = System.currentTimeMillis()
        for (rec in recordingDao.getActiveSync()) {
            recordingDao.markFailed(rec.id, "Interrupted (app was closed or restarted)", now)
        }
    }

    private fun cancelAlarm(recordingId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(buildAlarmPendingIntent(recordingId))
    }

    private fun buildAlarmPendingIntent(recordingId: Long): PendingIntent {
        val intent = Intent(context, RecordingAlarmReceiver::class.java).apply {
            putExtra(RecordingService.EXTRA_RECORDING_ID, recordingId)
        }
        return PendingIntent.getBroadcast(
            context,
            recordingId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val STATUS_SCHEDULED = "SCHEDULED"
        const val STATUS_RECORDING = "RECORDING"
        const val STATUS_UPLOADING = "UPLOADING"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
    }
}
