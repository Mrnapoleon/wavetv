package com.wavetv.iptv

import android.content.Context
import com.wavetv.iptv.data.local.PreferencesRepository
import com.wavetv.iptv.data.local.WaveTvDatabase
import com.wavetv.iptv.data.repository.IptvRepository
import com.wavetv.iptv.drive.DriveAuthRepository
import com.wavetv.iptv.drive.GoogleDriveClient
import com.wavetv.iptv.drive.GoogleDriveResumableUploader
import com.wavetv.iptv.dvr.DvrManager
import com.wavetv.iptv.dvr.LocalDvrClient
import com.wavetv.iptv.player.PlayerController
import com.wavetv.iptv.sports.SportsScheduleRepository
import com.wavetv.iptv.update.OtaUpdateManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: WaveTvDatabase by lazy {
        WaveTvDatabase.getInstance(appContext)
    }

    val preferencesRepository: PreferencesRepository by lazy {
        PreferencesRepository(appContext)
    }

    val watchHistoryRepository: com.wavetv.iptv.data.local.WatchHistoryRepository by lazy {
        com.wavetv.iptv.data.local.WatchHistoryRepository(appContext)
    }

    val iptvRepository: IptvRepository by lazy {
        IptvRepository(
            context = appContext,
            database = database,
            playlistDao = database.playlistDao(),
            channelDao = database.channelDao(),
            epgDao = database.epgDao(),
            hiddenGroupDao = database.hiddenGroupDao(),
            preferencesRepository = preferencesRepository
        )
    }

    val driveAuthRepository: DriveAuthRepository by lazy {
        DriveAuthRepository(appContext)
    }

    val googleDriveClient: GoogleDriveClient by lazy {
        GoogleDriveClient(
            httpClient = iptvRepository.httpClient,
            authRepository = driveAuthRepository
        )
    }

    val googleDriveResumableUploader: GoogleDriveResumableUploader by lazy {
        GoogleDriveResumableUploader(
            httpClient = iptvRepository.httpClient,
            driveClient = googleDriveClient
        )
    }

    val localDvrClient: LocalDvrClient by lazy {
        LocalDvrClient(iptvRepository.httpClient)
    }

    val dvrManager: DvrManager by lazy {
        DvrManager(
            context = appContext,
            recordingDao = database.recordingDao(),
            playlistDao = database.playlistDao(),
            preferencesRepository = preferencesRepository,
            driveAuthRepository = driveAuthRepository,
            googleDriveClient = googleDriveClient,
            localDvrClient = localDvrClient
        )
    }

    val playerController: PlayerController by lazy {
        val settings = preferencesRepository.settings.value
        PlayerController(
            context = appContext,
            httpClient = iptvRepository.httpClient,
            initialBufferProfile = settings.bufferProfile,
            initialResizeMode = settings.defaultResizeMode,
            initialTimeshiftMinutes = settings.timeshiftMinutes
        )
    }

    val sportsScheduleRepository: SportsScheduleRepository by lazy {
        SportsScheduleRepository(iptvRepository.httpClient)
    }

    val otaUpdateManager: OtaUpdateManager by lazy {
        OtaUpdateManager(
            context = appContext,
            httpClient = iptvRepository.httpClient
        )
    }
}
