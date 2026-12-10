package com.wavetv.iptv

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.wavetv.iptv.network.StreamMirrorResolver
import com.wavetv.iptv.player.PipHelper
import com.wavetv.iptv.sports.SportsFixture
import com.wavetv.iptv.ui.components.AccountRequiredDialog
import com.wavetv.iptv.ui.components.CuratedAccountDialog
import com.wavetv.iptv.ui.components.DockedMiniPlayerOverlay
import com.wavetv.iptv.ui.components.DriveDeviceSignInDialog
import com.wavetv.iptv.ui.components.FixtureActionDialog
import com.wavetv.iptv.ui.components.MobileBottomNavBar
import com.wavetv.iptv.ui.components.OtaUpdateDialog
import com.wavetv.iptv.ui.components.PortraitPlayerChannelPanel
import com.wavetv.iptv.ui.components.SharedPlayerSurface
import com.wavetv.iptv.ui.components.TopNavBar
import com.wavetv.iptv.ui.screens.FullscreenPlayerScreen
import com.wavetv.iptv.ui.screens.HomeScreen
import com.wavetv.iptv.ui.screens.LibraryScreen
import com.wavetv.iptv.ui.screens.LiveGuideScreen
import com.wavetv.iptv.ui.screens.QrSetupScreen
import com.wavetv.iptv.ui.screens.SearchScreen
import com.wavetv.iptv.ui.screens.SettingsScreen
import com.wavetv.iptv.ui.screens.SportsHubScreen
import com.wavetv.iptv.ui.theme.LocalWaveLayout
import com.wavetv.iptv.ui.theme.WaveColors
import com.wavetv.iptv.ui.theme.WaveLayoutMode
import com.wavetv.iptv.ui.theme.WaveTvTheme
import com.wavetv.iptv.update.InstallLaunchResult
import com.wavetv.iptv.update.OtaUpdateState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as WaveTvApplication).container)
    }

    private val isInPipState = mutableStateOf(false)
    private var isTvDevice: Boolean = true
    private val forcedPhoneOrientationState = mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    private var canUseHandsetPip: Boolean = false
    private var allowAutoPip: Boolean = false
    private var latestVideoBounds: Rect? = null
    private var pipReceiverRegistered: Boolean = false

    private val pipControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_PIP_CONTROL) return
            when (intent.getStringExtra(EXTRA_PIP_CMD)) {
                CMD_PLAY_PAUSE -> viewModel.playerController.togglePlayPause()
                CMD_PREV -> {
                    if (viewModel.playerState.value.isDvrPlayback) {
                        viewModel.playerController.seekBy(-15_000L)
                    } else {
                        viewModel.zapChannel(-1)
                    }
                }
                CMD_NEXT -> {
                    if (viewModel.playerState.value.isDvrPlayback) {
                        viewModel.playerController.seekBy(30_000L)
                    } else {
                        viewModel.zapChannel(+1)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTvDevice = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        viewModel.setIsTvDevice(isTvDevice)
        if (isTvDevice) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        updateSystemBars(resources.configuration)

        canUseHandsetPip = PipHelper.isHandsetPipSupported(this)
        if (canUseHandsetPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.registerReceiver(
                this,
                pipControlReceiver,
                IntentFilter(ACTION_PIP_CONTROL),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            pipReceiverRegistered = true
        }

        setContent {
            val isInPipMode by isInPipState
            val forcedPhoneOrientation by forcedPhoneOrientationState
            WaveTvTheme {
                WaveTvApp(
                    viewModel = viewModel,
                    isTvDevice = isTvDevice,
                    isInPipMode = isInPipMode,
                    isPhoneLandscapeForced = forcedPhoneOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
                    canUseHandsetPip = canUseHandsetPip,
                    onUpdatePipState = { autoEnter ->
                        if (canUseHandsetPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            refreshPipParams(autoEnter)
                        }
                    },
                    onVideoBoundsChanged = { rect -> latestVideoBounds = rect },
                    onEnterPip = if (canUseHandsetPip) ({ requestEnterPip() }) else null,
                    onToggleOrientation = if (!isTvDevice) ({ togglePhoneFullscreenOrientation() }) else null,
                    onResetOrientationOverride = { resetPhoneOrientationOverride() },
                    onFinishApp = { finish() }
                )
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isInPipState.value) {
            updateSystemBars(newConfig)
        }
    }

    private fun togglePhoneFullscreenOrientation() {
        if (isTvDevice) return
        val currentlyPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (currentlyPortrait) {
            forcedPhoneOrientationState.intValue = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            requestedOrientation = forcedPhoneOrientationState.intValue
        } else {
            val autoRotateEnabled = runCatching {
                Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
            }.getOrDefault(false)
            forcedPhoneOrientationState.intValue = if (autoRotateEnabled) {
                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            requestedOrientation = forcedPhoneOrientationState.intValue
        }
    }

    private fun resetPhoneOrientationOverride() {
        if (isTvDevice) return
        if (forcedPhoneOrientationState.intValue != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            forcedPhoneOrientationState.intValue = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    override fun onDestroy() {
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipControlReceiver) }
            pipReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (canUseHandsetPip &&
            allowAutoPip &&
            Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S &&
            !isInPictureInPictureMode
        ) {
            requestEnterPip()
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipState.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            viewModel.onEnterPipMode()
        } else if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            // User tapped 'X' to close the PiP window: release the 1-connection stream immediately
            viewModel.onPipDismissed()
        } else {
            updateSystemBars(newConfig)
        }
    }

    private fun requestEnterPip() {
        if (!canUseHandsetPip || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        viewModel.onEnterPipMode()
        runCatching {
            enterPictureInPictureMode(buildPipParams(allowAutoPip))
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun refreshPipParams(autoEnter: Boolean) {
        allowAutoPip = autoEnter
        runCatching {
            setPictureInPictureParams(buildPipParams(autoEnter))
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val state = viewModel.playerState.value
        val (num, den) = PipHelper.clampAspectRatio(state.videoAspectRatio)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(num, den))
            .setActions(buildPipActions(isPlaying = state.isPlaying, isDvr = state.isDvrPlayback))

        latestVideoBounds?.takeIf { it.width() > 0 && it.height() > 0 }?.let { rect ->
            builder.setSourceRectHint(rect)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true)
            builder.setAutoEnterEnabled(autoEnter)
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipActions(isPlaying: Boolean, isDvr: Boolean): List<RemoteAction> {
        fun pendingCmd(reqCode: Int, cmd: String): PendingIntent {
            val intent = Intent(ACTION_PIP_CONTROL)
                .setPackage(packageName)
                .putExtra(EXTRA_PIP_CMD, cmd)
            return PendingIntent.getBroadcast(
                this,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val prevLabel = if (isDvr) "Rewind 15s" else "Previous Channel"
        val playPauseLabel = if (isPlaying) "Pause" else "Play"
        val nextLabel = if (isDvr) "Forward 30s" else "Next Channel"

        return listOf(
            RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                prevLabel,
                prevLabel,
                pendingCmd(101, CMD_PREV)
            ),
            RemoteAction(
                Icon.createWithResource(
                    this,
                    if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                ),
                playPauseLabel,
                playPauseLabel,
                pendingCmd(102, CMD_PLAY_PAUSE)
            ),
            RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_next),
                nextLabel,
                nextLabel,
                pendingCmd(103, CMD_NEXT)
            )
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isInPipState.value) {
            updateSystemBars(resources.configuration)
        }
    }

    private fun updateSystemBars(config: Configuration = resources.configuration) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val showPhonePortraitBars = !isTvDevice &&
            !isInPipState.value &&
            config.orientation == Configuration.ORIENTATION_PORTRAIT
        if (showPhonePortraitBars) {
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val ACTION_PIP_CONTROL = "com.wavetv.iptv.ACTION_PIP_CONTROL"
        private const val EXTRA_PIP_CMD = "pip_cmd"
        private const val CMD_PLAY_PAUSE = "play_pause"
        private const val CMD_PREV = "prev"
        private const val CMD_NEXT = "next"
    }
}

@Composable
private fun WaveTvApp(
    viewModel: MainViewModel,
    isTvDevice: Boolean,
    isInPipMode: Boolean,
    isPhoneLandscapeForced: Boolean,
    canUseHandsetPip: Boolean,
    onUpdatePipState: (Boolean) -> Unit,
    onVideoBoundsChanged: (Rect) -> Unit,
    onEnterPip: (() -> Unit)?,
    onToggleOrientation: (() -> Unit)?,
    onResetOrientationOverride: () -> Unit,
    onFinishApp: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val layoutMode = remember(
        isTvDevice,
        configuration.orientation,
        configuration.screenWidthDp,
        configuration.screenHeightDp
    ) {
        WaveLayoutMode(
            isTv = isTvDevice,
            isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT,
            screenWidthDp = configuration.screenWidthDp,
            screenHeightDp = configuration.screenHeightDp
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.onAppStopped()
                Lifecycle.Event.ON_START -> viewModel.onAppStarted()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val currentRoute by viewModel.currentRoute.collectAsState()
    val backgroundRoute by viewModel.backgroundRoute.collectAsState()
    val nowMs by viewModel.nowMs.collectAsState()
    val epgWindowStartMs by viewModel.epgWindowStartMs.collectAsState()
    val selectedGuideGroup by viewModel.selectedGuideGroup.collectAsState()
    val programsByTvgId by viewModel.programsByTvgId.collectAsState()
    val nowNextByTvgId by viewModel.nowNextByTvgId.collectAsState()
    val searchState by viewModel.searchState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val syncStatus by viewModel.syncStatus.collectAsState()
    val playerState by viewModel.playerState.collectAsState()
    val hasActiveWatchSession by viewModel.hasActiveWatchSession.collectAsState()
    val driveState by viewModel.driveState.collectAsState()
    val activeRecording by viewModel.activeRecording.collectAsState()
    val driveRecordings by viewModel.driveRecordings.collectAsState()
    val isLoadingDriveRecordings by viewModel.isLoadingDriveRecordings.collectAsState()
    val scheduledRecordings by viewModel.scheduledRecordings.collectAsState()
    val dvrMessage by viewModel.dvrMessage.collectAsState()
    val openRecordingsTrigger by viewModel.openRecordingsTrigger.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val otaState by viewModel.otaState.collectAsState()
    val needsCuratedAccountLogin by viewModel.needsCuratedAccountLogin.collectAsState()
    val showAccountRequiredPrompt by viewModel.showAccountRequiredPrompt.collectAsState()

    LaunchedEffect(currentRoute, playerState.isDvrPlayback) {
        if (currentRoute != AppRoute.FULLSCREEN && !playerState.isDvrPlayback) {
            onResetOrientationOverride()
        }
    }

    LaunchedEffect(dvrMessage) {
        val msg = dvrMessage
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            viewModel.clearDvrMessage()
        }
    }
    val visibleChannels by viewModel.visibleChannels.collectAsState()
    val filteredGuideChannels by viewModel.filteredGuideChannels.collectAsState()
    val favoriteChannels by viewModel.favoriteChannels.collectAsState()
    val recentChannels by viewModel.recentChannels.collectAsState()
    val topPicks by viewModel.topPicks.collectAsState()
    val resolvedFixtures by viewModel.resolvedFixtures.collectAsState()
    val homeFeaturedFixtures by viewModel.homeFeaturedFixtures.collectAsState()
    val sportsLoading by viewModel.sportsLoading.collectAsState()
    val visibleGroups by viewModel.visibleGroups.collectAsState()
    val allGroups by viewModel.allGroups.collectAsState()
    val hiddenGroups by viewModel.hiddenGroups.collectAsState()
    val hiddenChannels by viewModel.hiddenChannels.collectAsState()
    val totalChannelCount by viewModel.totalChannelCount.collectAsState()
    val totalProgramCount by viewModel.totalProgramCount.collectAsState()

    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var showDriveDeviceSignIn by remember { mutableStateOf(false) }
    var showManualOtaDialog by remember { mutableStateOf(false) }
    var showExitWhileStreamingPrompt by remember { mutableStateOf(false) }
    var showGlobalCuratedAccountDialog by remember { mutableStateOf(false) }
    var selectedFixture by remember { mutableStateOf<SportsFixture?>(null) }
    val guideChannelListState = rememberLazyListState()
    val guideGroupListState = rememberLazyListState()
    val guideTimelineScrollState = rememberScrollState()
    val homeListState = rememberLazyListState()
    val homeRowStates = remember { mutableMapOf<String, LazyListState>() }
    var lastHomeSelection by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var pendingHomeFocusTarget by remember { mutableStateOf<Pair<String, Long>?>(null) }

    val handleExitFullscreen: () -> Unit = {
        val playingId = playerState.currentChannel?.id
        onResetOrientationOverride()
        viewModel.exitFullscreen()
        if (viewModel.currentRoute.value == AppRoute.HOME) {
            val saved = lastHomeSelection
            if (saved != null) {
                val targetChannelId = if (saved.first == "row_recents") {
                    playingId ?: saved.second
                } else {
                    saved.second
                }
                pendingHomeFocusTarget = saved.first to targetChannelId
            }
        }
    }

    CompositionLocalProvider(LocalWaveLayout provides layoutMode) {
        selectedFixture?.let { fx ->
            if (!isInPipMode) {
                FixtureActionDialog(
                    fixture = fx,
                    onWatchChannel = { ch ->
                        if (playerState.hasActiveLiveStream && playerState.currentChannel?.id == ch.id) {
                            viewModel.resumeFullscreen()
                        } else {
                            viewModel.openFullscreenChannel(ch)
                        }
                    },
                    onRecordOrSchedule = { item, ch -> viewModel.scheduleFixtureRecording(item, ch) },
                    onDismiss = { selectedFixture = null },
                    onSearchBroadcaster = { term ->
                        viewModel.updateSearchQuery(term)
                        viewModel.navigateTo(AppRoute.SEARCH)
                    },
                    isHomeDvr = driveState.accountEmail.startsWith("Home Server DVR")
                )
            }
        }

        if (showDriveDeviceSignIn && !isInPipMode) {
            DriveDeviceSignInDialog(
                googleDriveClient = viewModel.googleDriveClient,
                driveState = driveState,
                onConnected = { viewModel.refreshDriveRecordings() },
                onOpenPhoneQrFallback = {
                    showDriveDeviceSignIn = false
                    if (currentRoute == AppRoute.FULLSCREEN) {
                        viewModel.exitFullscreen()
                    }
                    viewModel.navigateTo(AppRoute.QR_SETUP)
                },
                onDismiss = { showDriveDeviceSignIn = false }
            )
        }

        if (showAccountRequiredPrompt && !isInPipMode) {
            AccountRequiredDialog(
                onEnterAccount = {
                    viewModel.dismissAccountRequiredPrompt()
                    showGlobalCuratedAccountDialog = true
                },
                onOpenPhoneQr = {
                    viewModel.dismissAccountRequiredPrompt()
                    if (currentRoute == AppRoute.FULLSCREEN) {
                        viewModel.exitFullscreen()
                    }
                    viewModel.navigateTo(AppRoute.QR_SETUP)
                },
                onDismiss = { viewModel.dismissAccountRequiredPrompt() }
            )
        }

        if (showGlobalCuratedAccountDialog && !isInPipMode) {
            val effectiveCreds = StreamMirrorResolver.resolveEffectiveCredentials(
                customHost = settings.customStreamHost,
                customUsername = settings.customStreamUsername,
                customPassword = settings.customStreamPassword,
                buildHost = BuildConfig.DEFAULT_STREAM_HOST,
                buildUsername = BuildConfig.DEFAULT_STREAM_USERNAME,
                buildPassword = BuildConfig.DEFAULT_STREAM_PASSWORD
            )
            CuratedAccountDialog(
                initialHost = effectiveCreds.host,
                initialUsername = if (effectiveCreds.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE) {
                    effectiveCreds.username
                } else {
                    ""
                },
                hasCustomOverride = effectiveCreds.source == StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE,
                onSave = { h, u, p ->
                    viewModel.updateCuratedStreamAccount(h, u, p)
                    showGlobalCuratedAccountDialog = false
                },
                onReset = {
                    viewModel.clearCuratedStreamAccount()
                    showGlobalCuratedAccountDialog = false
                },
                onDismiss = { showGlobalCuratedAccountDialog = false },
                onOpenPhoneQr = {
                    showGlobalCuratedAccountDialog = false
                    viewModel.navigateTo(AppRoute.QR_SETUP)
                }
            )
        }

        val otaBadgeVersion = when (val st = otaState) {
            is OtaUpdateState.Available -> st.manifest.versionName
            is OtaUpdateState.ReadyToInstall -> st.manifest.versionName
            is OtaUpdateState.Downloading -> st.manifest.versionName
            else -> null
        }
        val shouldShowOtaDialog = !isInPipMode &&
            currentRoute != AppRoute.FULLSCREEN &&
            (
                showManualOtaDialog ||
                    (otaState is OtaUpdateState.Available && !(otaState as OtaUpdateState.Available).dismissedBanner) ||
                    otaState is OtaUpdateState.Downloading ||
                    (otaState is OtaUpdateState.ReadyToInstall && !(otaState as OtaUpdateState.ReadyToInstall).dismissedBanner)
                )
        if (shouldShowOtaDialog) {
            OtaUpdateDialog(
                otaState = otaState,
                onCheckAgain = { viewModel.checkForUpdatesManual() },
                onStartDownload = { viewModel.downloadOtaUpdate(it) },
                onCancelDownload = {
                    viewModel.cancelOtaDownload()
                    showManualOtaDialog = false
                },
                onInstallNow = { apkFile ->
                    viewModel.stopPlaybackForOtaInstall()
                    val act = context as? Activity ?: return@OtaUpdateDialog
                    when (val res = viewModel.otaUpdateManager.launchInstaller(act, apkFile)) {
                        InstallLaunchResult.Launched -> Unit
                        is InstallLaunchResult.NeedsUnknownSourcesPermission -> {
                            Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                        }
                        is InstallLaunchResult.Failed -> {
                            Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onDismiss = {
                    showManualOtaDialog = false
                    viewModel.dismissOtaPrompt()
                }
            )
        }

        val shouldAutoEnterPip = PipHelper.shouldEnableAutoPip(
            isHandsetPipSupported = canUseHandsetPip,
            currentRoute = currentRoute,
            hasActiveWatchSession = hasActiveWatchSession,
            hasActiveLiveStream = playerState.hasActiveLiveStream,
            isDvrPlayback = playerState.isDvrPlayback,
            isPlaying = playerState.isPlaying
        )

        LaunchedEffect(
            canUseHandsetPip,
            shouldAutoEnterPip,
            playerState.isPlaying,
            playerState.isDvrPlayback,
            playerState.videoAspectRatio
        ) {
            if (canUseHandsetPip) {
                onUpdatePipState(shouldAutoEnterPip)
            }
        }

        val hasBackgroundVideo = !isInPipMode &&
            currentRoute != AppRoute.FULLSCREEN &&
            currentRoute != AppRoute.QR_SETUP &&
            playerState.hasActiveLiveStream
        val showVideoSurface = isInPipMode ||
            currentRoute == AppRoute.FULLSCREEN ||
            playerState.isDvrPlayback ||
            hasBackgroundVideo

        DisposableEffect(context, showVideoSurface) {
            val window = (context as? Activity)?.window
            if (showVideoSurface) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose {
                if (!showVideoSurface) {
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        if (showExitWhileStreamingPrompt && !isInPipMode) {
            com.wavetv.iptv.ui.components.ConfirmDialog(
                title = "Exit WaveTV?",
                message = "${playerState.currentChannel?.name ?: "Live TV"} is still playing. Stop it and exit, or keep watching?",
                confirmLabel = "Stop & Exit",
                cancelLabel = "Keep Watching",
                onConfirm = {
                    viewModel.stopBackgroundStream()
                    onFinishApp()
                },
                onCancel = { viewModel.resumeFullscreen() },
                onDismiss = { showExitWhileStreamingPrompt = false }
            )
        }

        BackHandler(enabled = true) {
            when (currentRoute) {
                AppRoute.FULLSCREEN -> {
                    if (!isTvDevice && !layoutMode.isCompactPortrait && isPhoneLandscapeForced) {
                        onResetOrientationOverride()
                    } else {
                        handleExitFullscreen()
                    }
                }
                AppRoute.QR_SETUP -> viewModel.navigateBackFromQr()
                AppRoute.SETTINGS,
                AppRoute.SEARCH,
                AppRoute.SPORTS,
                AppRoute.LIVE,
                AppRoute.LIBRARY -> viewModel.navigateTo(AppRoute.HOME)
                AppRoute.HOME -> {
                    if (playerState.hasActiveLiveStream) {
                        showExitWhileStreamingPrompt = true
                    } else if (!settings.confirmExitOnBack) {
                        onFinishApp()
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastBackPressMs < 2000L) {
                            onFinishApp()
                        } else {
                            lastBackPressMs = now
                            Toast.makeText(context, "Press Back again to exit WaveTV", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        val renderRoute: @Composable (AppRoute, Boolean) -> Unit = { routeToRender, hasBgOverlay ->
            when (routeToRender) {
                AppRoute.HOME -> HomeScreen(
                    visibleChannels = visibleChannels,
                    favoriteChannels = favoriteChannels,
                    recentChannels = recentChannels,
                    visibleGroups = visibleGroups,
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    settings = settings,
                    syncStatus = syncStatus,
                    playerController = viewModel.playerController,
                    playerState = playerState,
                    onWatchChannel = { viewModel.openFullscreenChannel(it) },
                    onToggleFavorite = { viewModel.toggleFavorite(it) },
                    onHideChannel = { viewModel.setChannelHidden(it, true) },
                    onHideGroup = { viewModel.hideGroup(it) },
                    onOpenQrSetup = { viewModel.navigateTo(AppRoute.QR_SETUP) },
                    onOpenSettings = { viewModel.navigateTo(AppRoute.SETTINGS) },
                    onTrySampleStreams = { viewModel.addSampleDemoPlaylist() },
                    listState = homeListState,
                    rowStates = homeRowStates,
                    pendingFocusTarget = pendingHomeFocusTarget,
                    onFocusRestored = { pendingHomeFocusTarget = null },
                    topPicks = topPicks,
                    featuredFixtures = homeFeaturedFixtures,
                    onSelectFixture = { selectedFixture = it },
                    onOpenSportsHub = { viewModel.navigateTo(AppRoute.SPORTS) },
                    onWatchChannelFromRow = { rowKey, ch ->
                        lastHomeSelection = rowKey to ch.id
                        when {
                            rowKey.startsWith("group_") -> viewModel.selectGuideGroup(rowKey.removePrefix("group_"))
                            rowKey == "row_favorites" -> viewModel.selectGuideGroup("Favorites")
                            rowKey == "row_recents" -> viewModel.selectGuideGroup("Recent")
                        }
                        if (playerState.hasActiveLiveStream && playerState.currentChannel?.id == ch.id) {
                            viewModel.resumeFullscreen()
                        } else {
                            viewModel.openFullscreenChannel(ch)
                        }
                    },
                    onResumeFullscreen = { viewModel.resumeFullscreen() },
                    onStopBackgroundStream = { viewModel.stopBackgroundStream() },
                    needsCuratedAccountLogin = needsCuratedAccountLogin,
                    onOpenCuratedAccountDialog = { showGlobalCuratedAccountDialog = true }
                )

                AppRoute.SPORTS -> SportsHubScreen(
                    fixtures = resolvedFixtures,
                    isLoading = sportsLoading,
                    nowMs = nowMs,
                    hasBackgroundStream = hasBgOverlay,
                    onSelectDate = { viewModel.loadSportsDate(it) },
                    onRefresh = { viewModel.refreshSportsFixtures(force = true) },
                    onSelectFixture = { selectedFixture = it }
                )

                AppRoute.LIVE -> LiveGuideScreen(
                    channels = filteredGuideChannels,
                    visibleGroups = visibleGroups,
                    selectedGroup = selectedGuideGroup,
                    focusedChannelFlow = viewModel.focusedGuideChannel,
                    programsByTvgId = programsByTvgId,
                    nowNextByTvgId = nowNextByTvgId,
                    epgWindowStartMs = epgWindowStartMs,
                    nowMs = nowMs,
                    settings = settings,
                    playerController = viewModel.playerController,
                    playerState = playerState,
                    activeRecording = activeRecording,
                    scheduledRecordings = scheduledRecordings,
                    driveState = driveState,
                    onSelectGroup = { viewModel.selectGuideGroup(it) },
                    onFocusChannel = { viewModel.onGuideChannelFocused(it) },
                    onWatchChannel = { ch ->
                        if (playerState.hasActiveLiveStream && playerState.currentChannel?.id == ch.id) {
                            viewModel.resumeFullscreen()
                        } else {
                            viewModel.openFullscreenChannel(ch)
                        }
                    },
                    onToggleFavorite = { viewModel.toggleFavorite(it) },
                    onHideChannel = { viewModel.setChannelHidden(it, true) },
                    onHideGroup = { viewModel.hideGroup(it) },
                    onRecordChannelNow = { ch, prog, mins -> viewModel.startRecordingNow(ch, prog, mins) },
                    onStopRecording = { viewModel.stopActiveRecording() },
                    onScheduleRecording = { ch, prog -> viewModel.scheduleRecording(ch, prog) },
                    onCancelScheduled = { viewModel.cancelScheduledRecording(it) },
                    onOpenQrSetup = {
                        if (driveState.hasTvDeviceClient) showDriveDeviceSignIn = true
                        else viewModel.navigateTo(AppRoute.QR_SETUP)
                    },
                    onShiftWindowHours = { viewModel.shiftEpgWindowHours(it) },
                    onJumpToNow = { viewModel.jumpEpgToNow() },
                    onViewportChanged = { first, count -> viewModel.onGuideViewportChanged(first, count) },
                    onOpenSettings = { viewModel.navigateTo(AppRoute.SETTINGS) },
                    channelListState = guideChannelListState,
                    groupListState = guideGroupListState,
                    timelineScrollState = guideTimelineScrollState
                )

                AppRoute.LIBRARY -> LibraryScreen(
                    favoriteChannels = favoriteChannels,
                    recentChannels = recentChannels,
                    allGroups = allGroups,
                    hiddenGroups = hiddenGroups,
                    hiddenChannels = hiddenChannels,
                    driveState = driveState,
                    activeRecording = activeRecording,
                    driveRecordings = driveRecordings,
                    isLoadingDriveRecordings = isLoadingDriveRecordings,
                    scheduledRecordings = scheduledRecordings,
                    dvrMaxRetentionHours = settings.dvrMaxRetentionHours,
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    openRecordingsTrigger = openRecordingsTrigger,
                    onWatchChannel = { ch ->
                        if (playerState.hasActiveLiveStream && playerState.currentChannel?.id == ch.id) {
                            viewModel.resumeFullscreen()
                        } else {
                            viewModel.openFullscreenChannel(ch)
                        }
                    },
                    onToggleFavorite = { viewModel.toggleFavorite(it) },
                    onSetChannelHidden = { id, hidden -> viewModel.setChannelHidden(id, hidden) },
                    onHideGroup = { viewModel.hideGroup(it) },
                    onUnhideGroup = { viewModel.unhideGroup(it) },
                    onStopActiveRecording = { viewModel.stopActiveRecording() },
                    onRefreshDriveRecordings = { viewModel.refreshDriveRecordings() },
                    onPlayDriveRecording = { viewModel.playDriveRecording(it) },
                    onDeleteDriveRecording = { viewModel.deleteDriveRecording(it) },
                    onCancelScheduledRecording = { viewModel.cancelScheduledRecording(it) },
                    onOpenQrSetup = { viewModel.navigateTo(AppRoute.QR_SETUP) },
                    onOpenDriveSignIn = { showDriveDeviceSignIn = true },
                    hasBackgroundStream = hasBgOverlay
                )

                AppRoute.SEARCH -> SearchScreen(
                    searchState = searchState,
                    nowNextByTvgId = nowNextByTvgId,
                    nowMs = nowMs,
                    onQueryChange = { viewModel.updateSearchQuery(it) },
                    onWatchChannel = { ch ->
                        if (playerState.hasActiveLiveStream && playerState.currentChannel?.id == ch.id) {
                            viewModel.resumeFullscreen()
                        } else {
                            viewModel.openFullscreenChannel(ch)
                        }
                    },
                    onWatchChannelById = { id ->
                        if (playerState.hasActiveLiveStream && playerState.currentChannel?.id == id) {
                            viewModel.resumeFullscreen()
                        } else {
                            viewModel.openChannelById(id)
                        }
                    },
                    onBack = { viewModel.navigateTo(AppRoute.HOME) },
                    hasBackgroundStream = hasBgOverlay
                )

                AppRoute.SETTINGS -> SettingsScreen(
                    playlists = playlists,
                    settings = settings,
                    syncStatus = syncStatus,
                    totalChannels = totalChannelCount,
                    totalPrograms = totalProgramCount,
                    driveState = driveState,
                    onOpenQrSetup = { viewModel.navigateTo(AppRoute.QR_SETUP) },
                    onOpenDriveSignIn = { showDriveDeviceSignIn = true },
                    onDisconnectDrive = { viewModel.disconnectDrive() },
                    onAddPlaylist = { n, m, e, ua, off -> viewModel.addPlaylist(n, m, e, ua, off) },
                    onUpdatePlaylist = { pl, ref -> viewModel.updatePlaylist(pl, ref) },
                    onRefreshPlaylist = { viewModel.refreshPlaylist(it) },
                    onDeletePlaylist = { viewModel.deletePlaylist(it) },
                    onRefreshAll = { viewModel.refreshAll() },
                    onRefreshEpgAll = { viewModel.refreshEpgAll() },
                    onClearEpgCache = { viewModel.clearEpgCache() },
                    onTrySampleStreams = { viewModel.addSampleDemoPlaylist() },
                    onRestoreDefaultPlaylist = { viewModel.restoreDefaultPlaylist() },
                    onUpdateCuratedStreamAccount = { h, u, p -> viewModel.updateCuratedStreamAccount(h, u, p) },
                    onClearCuratedStreamAccount = { viewModel.clearCuratedStreamAccount() },
                    onSetUsSanDiegoFilter = { viewModel.setUsSanDiegoFilterEnabled(it) },
                    onSetGuideLivePreview = { viewModel.preferences.setGuideLivePreviewEnabled(it) },
                    onSetInvertZapKeys = { viewModel.preferences.setInvertZapKeys(it) },
                    onSetConfirmExitOnBack = { viewModel.preferences.setConfirmExitOnBack(it) },
                    onSetShowRemoteHints = { viewModel.preferences.setShowRemoteHints(it) },
                    onSetBufferProfile = { viewModel.setBufferProfile(it) },
                    onSetTimeshiftMinutes = { viewModel.setTimeshiftMinutes(it) },
                    onSetDefaultResizeMode = { viewModel.setDefaultResizeMode(it) },
                    onSetEpgRefreshHours = { viewModel.preferences.setEpgAutoRefreshHours(it) },
                    onSetDvrRetentionHours = { viewModel.preferences.setDvrMaxRetentionHours(it) },
                    otaState = otaState,
                    onCheckForUpdates = { viewModel.checkForUpdatesManual() },
                    onOpenUpdateDialog = { showManualOtaDialog = true }
                )

                AppRoute.QR_SETUP -> QrSetupScreen(
                    repository = viewModel.repository,
                    driveAuthRepository = viewModel.driveAuthRepository,
                    googleDriveClient = viewModel.googleDriveClient,
                    driveState = driveState,
                    playlists = playlists,
                    syncStatus = syncStatus,
                    onDoneGoToGuide = { viewModel.navigateTo(AppRoute.LIVE) },
                    onOpenDriveSignIn = { showDriveDeviceSignIn = true },
                    onBack = { viewModel.navigateBackFromQr() }
                )

                AppRoute.FULLSCREEN -> Unit
            }
        }

        if (layoutMode.isCompactPortrait && !isInPipMode) {
            val isPortraitPlayerExpanded = currentRoute == AppRoute.FULLSCREEN || playerState.isDvrPlayback
            val underlyingRoute = when {
                currentRoute != AppRoute.FULLSCREEN -> currentRoute
                backgroundRoute != AppRoute.FULLSCREEN -> backgroundRoute
                else -> AppRoute.HOME
            }
            val portraitScope = rememberCoroutineScope()
            val expansionAnim = remember { Animatable(if (isPortraitPlayerExpanded) 1f else 0f) }
            var isDraggingPortraitSheet by remember { mutableStateOf(false) }
            var isDraggingFromMini by remember { mutableStateOf(false) }

            LaunchedEffect(isPortraitPlayerExpanded, showVideoSurface) {
                if (!showVideoSurface) {
                    isDraggingFromMini = false
                    isDraggingPortraitSheet = false
                    expansionAnim.snapTo(0f)
                } else if (!isDraggingPortraitSheet) {
                    expansionAnim.animateTo(
                        targetValue = if (isPortraitPlayerExpanded) 1f else 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            }

            val isSheetSettledMinimized by remember(isPortraitPlayerExpanded, showVideoSurface) {
                derivedStateOf {
                    !showVideoSurface || (
                        !isPortraitPlayerExpanded &&
                            !isDraggingPortraitSheet &&
                            !isDraggingFromMini &&
                            !expansionAnim.isRunning &&
                            expansionAnim.value <= 0.005f
                        )
                }
            }
            val bottomNavRoute = if (isPortraitPlayerExpanded) currentRoute else underlyingRoute

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(WaveColors.BgPrimary)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) {
                    val density = LocalDensity.current
                    val stageWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val stageHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    val expandedWidthPx = stageWidthPx
                    val expandedHeightPx = expandedWidthPx * 9f / 16f
                    val expandedHeightDp = with(density) { expandedHeightPx.toDp() }
                    val miniWidthPx = with(density) { 204.dp.toPx() }.coerceAtMost(stageWidthPx * 0.62f)
                    val miniHeightPx = miniWidthPx * 9f / 16f
                    val marginPx = with(density) { 12.dp.toPx() }
                    val miniXPx = (stageWidthPx - miniWidthPx - marginPx).coerceAtLeast(0f)
                    val miniYPx = (stageHeightPx - miniHeightPx - marginPx).coerceAtLeast(0f)
                    val minScale = (miniWidthPx / expandedWidthPx).coerceIn(0.25f, 1f)
                    val dragRangePx = miniYPx.coerceAtLeast(1f)

                    val applyPortraitDragDelta: (Float) -> Unit = { screenDeltaY ->
                        isDraggingPortraitSheet = true
                        val next = (expansionAnim.value - screenDeltaY / dragRangePx).coerceIn(0f, 1f)
                        portraitScope.launch {
                            expansionAnim.snapTo(next)
                        }
                    }

                    val applyScaledPortraitDragDelta: (Float) -> Unit = { localDeltaY ->
                        val s = minScale + (1f - minScale) * expansionAnim.value.coerceIn(0f, 1f)
                        applyPortraitDragDelta(localDeltaY * s)
                    }

                    val onMiniDragDelta: (Float) -> Unit = { deltaY ->
                        val scaleFactor = if (isSheetSettledMinimized) {
                            1f
                        } else {
                            minScale + (1f - minScale) * expansionAnim.value.coerceIn(0f, 1f)
                        }
                        if (isSheetSettledMinimized) {
                            isDraggingFromMini = true
                        }
                        applyPortraitDragDelta(deltaY * scaleFactor)
                    }

                    val finishPortraitDrag: (Float) -> Unit = { screenTotalDragY ->
                        isDraggingPortraitSheet = false
                        isDraggingFromMini = false
                        val currentP = expansionAnim.value
                        val flingThresholdPx = with(density) { 44.dp.toPx() }
                        val shouldExpand = if (isPortraitPlayerExpanded) {
                            !(currentP < 0.78f || screenTotalDragY > flingThresholdPx)
                        } else {
                            currentP > 0.22f || screenTotalDragY < -flingThresholdPx
                        }
                        if (shouldExpand) {
                            if (!isPortraitPlayerExpanded) {
                                viewModel.resumeFullscreen()
                            }
                            portraitScope.launch {
                                expansionAnim.animateTo(
                                    1f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        } else {
                            if (isPortraitPlayerExpanded) {
                                handleExitFullscreen()
                            }
                            portraitScope.launch {
                                expansionAnim.animateTo(
                                    0f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        }
                    }

                    val finishScaledPortraitDrag: (Float) -> Unit = { localTotalDragY ->
                        val s = minScale + (1f - minScale) * expansionAnim.value.coerceIn(0f, 1f)
                        finishPortraitDrag(localTotalDragY * s)
                    }

                    // Layer 1: Underlying Browse / Live / Sports / Library screen (0 recompositions during drag)
                    Column(modifier = Modifier.fillMaxSize()) {
                        TopNavBar(
                            currentRoute = underlyingRoute,
                            nowMs = nowMs,
                            syncStatus = syncStatus,
                            activeRecording = activeRecording,
                            onSelectTab = { viewModel.selectTab(it) },
                            onOpenRecordings = { viewModel.openLibraryRecordings() },
                            onOpenSearch = { viewModel.navigateTo(AppRoute.SEARCH) },
                            onOpenSettings = { viewModel.navigateTo(AppRoute.SETTINGS) },
                            otaUpdateVersion = otaBadgeVersion,
                            onOpenOtaUpdate = { showManualOtaDialog = true }
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            renderRoute(underlyingRoute, false)
                        }
                    }

                    // Layer 2: Progressive dark scrim over underlying screen (draw-phase GPU alpha only)
                    if (showVideoSurface && !isSheetSettledMinimized) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = 0.56f * expansionAnim.value.coerceIn(0f, 1f)
                                }
                                .background(Color.Black)
                        )
                    }

                    // Layer 3: Sliding Portrait Channel Switcher below video (draw-phase GPU translationY & alpha)
                    if (showVideoSurface && !isSheetSettledMinimized) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = expandedHeightDp)
                                .graphicsLayer {
                                    val p = expansionAnim.value.coerceIn(0f, 1f)
                                    val curHeightPx = (miniWidthPx + (expandedWidthPx - miniWidthPx) * p) * 9f / 16f
                                    val curYPx = miniYPx * (1f - p)
                                    translationY = (curYPx + curHeightPx) - expandedHeightPx
                                    alpha = ((p - 0.12f) / 0.88f).coerceIn(0f, 1f)
                                }
                        ) {
                            PortraitPlayerChannelPanel(
                                playerState = playerState,
                                visibleChannels = visibleChannels,
                                favoriteChannels = favoriteChannels,
                                recentChannels = recentChannels,
                                visibleGroups = visibleGroups,
                                selectedGroup = selectedGuideGroup,
                                onSelectGroup = { viewModel.selectGuideGroup(it) },
                                nowNextByTvgId = nowNextByTvgId,
                                nowMs = nowMs,
                                onWatchChannel = { viewModel.openFullscreenChannel(it) },
                                onToggleFavorite = { viewModel.toggleFavorite(it) },
                                onExitFullscreen = handleExitFullscreen,
                                onRotateLandscape = onToggleOrientation,
                                onDragDelta = applyPortraitDragDelta,
                                onDragEnd = finishPortraitDrag
                            )
                        }
                    }

                    // Layer 4: Persistent 16:9 video box (GPU scale/translate during drag; fixed layout size)
                    if (showVideoSurface) {
                        val videoBoxModifier = if (isSheetSettledMinimized) {
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 12.dp)
                                .width(204.dp)
                                .aspectRatio(16f / 9f)
                                .shadow(10.dp, RoundedCornerShape(12.dp))
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black)
                                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                        } else {
                            Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .graphicsLayer {
                                    val p = expansionAnim.value.coerceIn(0f, 1f)
                                    val s = minScale + (1f - minScale) * p
                                    transformOrigin = TransformOrigin(0f, 0f)
                                    scaleX = s
                                    scaleY = s
                                    translationX = miniXPx * (1f - p)
                                    translationY = miniYPx * (1f - p)
                                    val cornerPx = (12.dp.toPx() * (1f - p)) / s.coerceAtLeast(0.25f)
                                    shape = RoundedCornerShape(cornerPx)
                                    clip = p < 0.995f
                                    shadowElevation = 10.dp.toPx() * (1f - p)
                                }
                                .background(Color.Black)
                        }

                        Box(modifier = videoBoxModifier) {
                            SharedPlayerSurface(
                                playerController = viewModel.playerController,
                                useTextureView = true,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        val b = coords.boundsInWindow()
                                        onVideoBoundsChanged(
                                            Rect(
                                                b.left.roundToInt(),
                                                b.top.roundToInt(),
                                                b.right.roundToInt(),
                                                b.bottom.roundToInt()
                                            )
                                        )
                                    }
                            )

                            if (!isSheetSettledMinimized && !isDraggingFromMini) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            alpha = ((expansionAnim.value - 0.55f) / 0.45f).coerceIn(0f, 1f)
                                        }
                                ) {
                                    FullscreenPlayerScreen(
                                        playerController = viewModel.playerController,
                                        playerState = playerState,
                                        visibleChannels = visibleChannels,
                                        favoriteChannels = favoriteChannels,
                                        recentChannels = recentChannels,
                                        visibleGroups = visibleGroups,
                                        selectedGroup = selectedGuideGroup,
                                        onSelectGroup = { viewModel.selectGuideGroup(it) },
                                        nowNextByTvgId = nowNextByTvgId,
                                        nowMs = nowMs,
                                        settings = settings,
                                        activeRecording = activeRecording,
                                        driveState = driveState,
                                        onWatchChannel = { viewModel.openFullscreenChannel(it) },
                                        onZapChannel = { viewModel.zapChannel(it) },
                                        onRecallLastChannel = { viewModel.recallLastChannel() },
                                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                                        onStartRecording = { ch, prog, mins -> viewModel.startRecordingNow(ch, prog, mins) },
                                        onStopRecording = { viewModel.stopActiveRecording() },
                                        onOpenQrSetup = {
                                            if (driveState.hasTvDeviceClient) showDriveDeviceSignIn = true
                                            else viewModel.navigateTo(AppRoute.QR_SETUP)
                                        },
                                        onExitFullscreen = handleExitFullscreen,
                                        onEnterPip = onEnterPip,
                                        onToggleOrientation = onToggleOrientation,
                                        onPortraitDragDelta = applyScaledPortraitDragDelta,
                                        onPortraitDragEnd = finishScaledPortraitDrag
                                    )
                                }
                            } else if (hasBackgroundVideo || isDraggingFromMini) {
                                val bgCh = playerState.currentChannel
                                DockedMiniPlayerOverlay(
                                    channel = bgCh,
                                    currentShowTitle = bgCh?.let { nowNextByTvgId[it.tvgId]?.now?.title },
                                    onExpand = { viewModel.resumeFullscreen() },
                                    onStop = { viewModel.stopBackgroundStream() },
                                    onEnterPip = onEnterPip,
                                    onRotateLandscape = {
                                        viewModel.resumeFullscreen()
                                        onToggleOrientation?.invoke()
                                    },
                                    onDragDelta = onMiniDragDelta,
                                    onDragEnd = finishScaledPortraitDrag
                                )
                            }
                        }
                    }
                }

                if (bottomNavRoute in setOf(
                        AppRoute.HOME,
                        AppRoute.SPORTS,
                        AppRoute.LIVE,
                        AppRoute.LIBRARY,
                        AppRoute.FULLSCREEN
                    )
                ) {
                    MobileBottomNavBar(
                        currentRoute = bottomNavRoute,
                        onSelectTab = { viewModel.selectTab(it) }
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (showVideoSurface) Color.Black else WaveColors.BgPrimary)
                    .onPreviewKeyEvent { ev ->
                        if (currentRoute != AppRoute.FULLSCREEN &&
                            hasBackgroundVideo &&
                            ev.type == KeyEventType.KeyDown
                        ) {
                            when (ev.nativeKeyEvent.keyCode) {
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                KeyEvent.KEYCODE_MEDIA_STOP,
                                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                                    viewModel.stopBackgroundStream()
                                    Toast.makeText(context, "Stopped background stream", Toast.LENGTH_SHORT).show()
                                    true
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
            ) {
                if (showVideoSurface) {
                    SharedPlayerSurface(
                        playerController = viewModel.playerController,
                        useTextureView = false,
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords ->
                                val b = coords.boundsInWindow()
                                onVideoBoundsChanged(
                                    Rect(
                                        b.left.roundToInt(),
                                        b.top.roundToInt(),
                                        b.right.roundToInt(),
                                        b.bottom.roundToInt()
                                    )
                                )
                            }
                    )
                }
                if (hasBackgroundVideo && !isInPipMode) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xB309090D))
                    )
                }

                if (!isInPipMode) {
                    if (currentRoute == AppRoute.FULLSCREEN) {
                        FullscreenPlayerScreen(
                            playerController = viewModel.playerController,
                            playerState = playerState,
                            visibleChannels = visibleChannels,
                            favoriteChannels = favoriteChannels,
                            recentChannels = recentChannels,
                            visibleGroups = visibleGroups,
                            selectedGroup = selectedGuideGroup,
                            onSelectGroup = { viewModel.selectGuideGroup(it) },
                            nowNextByTvgId = nowNextByTvgId,
                            nowMs = nowMs,
                            settings = settings,
                            activeRecording = activeRecording,
                            driveState = driveState,
                            onWatchChannel = { viewModel.openFullscreenChannel(it) },
                            onZapChannel = { viewModel.zapChannel(it) },
                            onRecallLastChannel = { viewModel.recallLastChannel() },
                            onToggleFavorite = { viewModel.toggleFavorite(it) },
                            onStartRecording = { ch, prog, mins -> viewModel.startRecordingNow(ch, prog, mins) },
                            onStopRecording = { viewModel.stopActiveRecording() },
                            onOpenQrSetup = {
                                if (driveState.hasTvDeviceClient) showDriveDeviceSignIn = true
                                else viewModel.navigateTo(AppRoute.QR_SETUP)
                            },
                            onExitFullscreen = handleExitFullscreen,
                            onEnterPip = onEnterPip,
                            onToggleOrientation = onToggleOrientation
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(if (hasBackgroundVideo) Color.Transparent else WaveColors.BgPrimary)
                        ) {
                            TopNavBar(
                                currentRoute = currentRoute,
                                nowMs = nowMs,
                                syncStatus = syncStatus,
                                activeRecording = activeRecording,
                                onSelectTab = { viewModel.selectTab(it) },
                                onOpenRecordings = { viewModel.openLibraryRecordings() },
                                onOpenSearch = { viewModel.navigateTo(AppRoute.SEARCH) },
                                onOpenSettings = { viewModel.navigateTo(AppRoute.SETTINGS) },
                                backgroundChannel = playerState.currentChannel?.takeIf { hasBackgroundVideo },
                                onResumeFullscreen = { viewModel.resumeFullscreen() },
                                onStopBackgroundStream = { viewModel.stopBackgroundStream() },
                                onEnterPip = onEnterPip?.takeIf { hasBackgroundVideo },
                                otaUpdateVersion = otaBadgeVersion,
                                onOpenOtaUpdate = { showManualOtaDialog = true }
                            )

                            Box(modifier = Modifier.weight(1f)) {
                                renderRoute(currentRoute, hasBackgroundVideo)
                            }
                        }
                    }
                }
            }
        }
    }
}
