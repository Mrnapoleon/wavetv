package com.wavetv.iptv.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.wavetv.iptv.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

sealed class OtaUpdateState {
    data object Idle : OtaUpdateState()
    data object Checking : OtaUpdateState()
    data class UpToDate(val checkedAtMs: Long) : OtaUpdateState()
    data class Available(
        val manifest: OtaManifest,
        val dismissedBanner: Boolean = false
    ) : OtaUpdateState()

    data class Downloading(
        val manifest: OtaManifest,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : OtaUpdateState()

    data class ReadyToInstall(
        val manifest: OtaManifest,
        val apkFile: File,
        val needsUnknownSourcesPermission: Boolean,
        val dismissedBanner: Boolean = false
    ) : OtaUpdateState()

    data class Error(
        val message: String,
        val manifest: OtaManifest? = null
    ) : OtaUpdateState()
}

sealed class InstallLaunchResult {
    data object Launched : InstallLaunchResult()
    data class NeedsUnknownSourcesPermission(val message: String) : InstallLaunchResult()
    data class Failed(val message: String) : InstallLaunchResult()
}

/**
 * Coordinates in-app OTA update manifest checks, authenticated/public APK downloads,
 * SHA-256 verification, and Android/Fire OS package installation.
 */
class OtaUpdateManager(
    context: Context,
    private val httpClient: OkHttpClient,
    private val manifestUrl: String = BuildConfig.OTA_MANIFEST_URL,
    private val otaTrack: String = BuildConfig.OTA_TRACK,
    private val authToken: String = BuildConfig.DEFAULT_LOCAL_DVR_TOKEN
) {
    private val appContext = context.applicationContext
    private val otaPrefs = appContext.getSharedPreferences("wavetv_ota", Context.MODE_PRIVATE)

    private fun isVersionDismissed(versionCode: Int): Boolean =
        otaPrefs.getInt(KEY_DISMISSED_VERSION, 0) >= versionCode

    private fun rememberDismissed(versionCode: Int) {
        otaPrefs.edit().putInt(KEY_DISMISSED_VERSION, versionCode).apply()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val _state = MutableStateFlow<OtaUpdateState>(OtaUpdateState.Idle)
    val state: StateFlow<OtaUpdateState> = _state.asStateFlow()

    private fun otaCacheDir(): File = File(appContext.cacheDir, "ota").apply { mkdirs() }

    fun cleanupStaleApks(keepFileName: String? = null) {
        val dir = File(appContext.cacheDir, "ota")
        if (!dir.exists()) return
        dir.listFiles()?.forEach { f ->
            if (f.name != keepFileName && (f.name.endsWith(".apk") || f.name.endsWith(".part"))) {
                runCatching { f.delete() }
            }
        }
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { appContext.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
        } else {
            true
        }
    }

    suspend fun checkForUpdates(silent: Boolean = false) = withContext(Dispatchers.IO) {
        val cur = _state.value
        if (cur is OtaUpdateState.Downloading || cur is OtaUpdateState.Checking) return@withContext
        if (manifestUrl.isBlank()) {
            if (!silent) {
                _state.value = OtaUpdateState.Error("OTA update URL is not configured")
            }
            return@withContext
        }

        if (!silent) {
            _state.value = OtaUpdateState.Checking
        }

        try {
            val reqBuilder = Request.Builder()
                .url(manifestUrl)
                .header("Cache-Control", "no-cache")
            if (OtaUpdatePolicy.shouldAttachAuthToken(manifestUrl, manifestUrl, authToken)) {
                reqBuilder.header("X-WaveTV-Token", authToken)
            }

            val manifest = httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw IOException("Not authorized to check $otaTrack updates (HTTP ${resp.code})")
                }
                if (!resp.isSuccessful) {
                    throw IOException("Update server returned HTTP ${resp.code}")
                }
                val body = resp.body?.string()?.trim().orEmpty()
                if (body.isEmpty()) throw IOException("Empty update manifest")
                OtaUpdatePolicy.parseManifest(body)
            }

            if (!OtaUpdatePolicy.isUpdateAvailable(BuildConfig.VERSION_CODE, manifest)) {
                _state.value = OtaUpdateState.UpToDate(System.currentTimeMillis())
                return@withContext
            }

            if (!OtaUpdatePolicy.isAllowedApkUrl(manifestUrl, manifest.apkUrl)) {
                throw IOException("Update download URL failed host/HTTPS validation")
            }

            val cachedApk = File(otaCacheDir(), "wavetv-v${manifest.versionCode}-${otaTrack}.apk")
            if (cachedApk.isFile && verifyFileSha256(cachedApk, manifest.sha256)) {
                _state.value = OtaUpdateState.ReadyToInstall(
                    manifest = manifest,
                    apkFile = cachedApk,
                    needsUnknownSourcesPermission = !canRequestPackageInstalls(),
                    dismissedBanner = silent && isVersionDismissed(manifest.versionCode)
                )
            } else {
                _state.value = OtaUpdateState.Available(
                    manifest = manifest,
                    // Only auto-popup once per version; afterwards the top-bar badge stays available
                    dismissedBanner = silent && isVersionDismissed(manifest.versionCode)
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (silent) {
                if (_state.value is OtaUpdateState.Checking) {
                    _state.value = OtaUpdateState.Idle
                }
            } else {
                _state.value = OtaUpdateState.Error(
                    message = e.message ?: "Could not check for updates"
                )
            }
        }
    }

    fun downloadUpdate(manifest: OtaManifest) {
        if (_state.value is OtaUpdateState.Downloading) return
        if (!OtaUpdatePolicy.isAllowedApkUrl(manifestUrl, manifest.apkUrl)) {
            _state.value = OtaUpdateState.Error("Blocked invalid OTA download URL", manifest)
            return
        }

        downloadJob?.cancel()
        downloadJob = scope.launch {
            val dir = otaCacheDir()
            val targetName = "wavetv-v${manifest.versionCode}-${otaTrack}.apk"
            val partFile = File(dir, "$targetName.part")
            val apkFile = File(dir, targetName)
            runCatching { partFile.delete() }
            runCatching { apkFile.delete() }

            _state.value = OtaUpdateState.Downloading(
                manifest = manifest,
                downloadedBytes = 0L,
                totalBytes = manifest.sizeBytes
            )

            try {
                val reqBuilder = Request.Builder().url(manifest.apkUrl)
                if (OtaUpdatePolicy.shouldAttachAuthToken(manifest.apkUrl, manifestUrl, authToken)) {
                    reqBuilder.header("X-WaveTV-Token", authToken)
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Download failed (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IOException("Empty download response")
                    val contentLen = body.contentLength().takeIf { it > 0L } ?: manifest.sizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(32 * 1024)
                    var downloaded = 0L
                    var lastEmitMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 150L) {
                                    lastEmitMs = now
                                    _state.value = OtaUpdateState.Downloading(
                                        manifest = manifest,
                                        downloadedBytes = downloaded,
                                        totalBytes = contentLen
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSha = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
                    if (!actualSha.equals(manifest.sha256, ignoreCase = true)) {
                        throw IOException("Download verification failed (SHA-256 mismatch)")
                    }
                }

                if (!partFile.renameTo(apkFile)) {
                    partFile.copyTo(apkFile, overwrite = true)
                    runCatching { partFile.delete() }
                }
                cleanupStaleApks(keepFileName = apkFile.name)

                _state.value = OtaUpdateState.ReadyToInstall(
                    manifest = manifest,
                    apkFile = apkFile,
                    needsUnknownSourcesPermission = !canRequestPackageInstalls()
                )
            } catch (ce: CancellationException) {
                runCatching { partFile.delete() }
                throw ce
            } catch (e: Exception) {
                runCatching { partFile.delete() }
                runCatching { apkFile.delete() }
                _state.value = OtaUpdateState.Error(
                    message = e.message ?: "Update download failed",
                    manifest = manifest
                )
            }
        }
    }

    fun cancelDownload() {
        val cur = _state.value
        downloadJob?.cancel()
        downloadJob = null
        cleanupStaleApks()
        if (cur is OtaUpdateState.Downloading) {
            _state.value = OtaUpdateState.Available(manifest = cur.manifest, dismissedBanner = true)
        }
    }

    fun dismissPrompt() {
        when (val cur = _state.value) {
            is OtaUpdateState.Available -> {
                rememberDismissed(cur.manifest.versionCode)
                if (!cur.dismissedBanner) _state.value = cur.copy(dismissedBanner = true)
            }
            is OtaUpdateState.ReadyToInstall -> {
                rememberDismissed(cur.manifest.versionCode)
                if (!cur.dismissedBanner) _state.value = cur.copy(dismissedBanner = true)
            }
            else -> Unit
        }
    }

    fun recheckInstallPermission() {
        val cur = _state.value
        if (cur is OtaUpdateState.ReadyToInstall) {
            val needs = !canRequestPackageInstalls()
            if (cur.needsUnknownSourcesPermission != needs) {
                _state.value = cur.copy(needsUnknownSourcesPermission = needs)
            }
        }
    }

    fun launchInstaller(activity: Activity, apkFile: File): InstallLaunchResult {
        if (!apkFile.isFile) {
            _state.value = OtaUpdateState.Idle
            return InstallLaunchResult.Failed("Update APK is missing — check for updates again.")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            val openedSettings = runCatching {
                activity.startActivity(permIntent)
            }.isSuccess
            if (openedSettings) {
                recheckInstallPermission()
                return InstallLaunchResult.NeedsUnknownSourcesPermission(
                    "Enable \"Install unknown apps\" for WaveTV, then tap Install Now again."
                )
            }
            // Fire OS / custom TV builds may omit ACTION_MANAGE_UNKNOWN_APP_SOURCES: fall through to installer
        }

        return runCatching {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(installIntent)
            InstallLaunchResult.Launched
        }.getOrElse { err ->
            InstallLaunchResult.Failed(
                err.localizedMessage ?: "Could not open Android package installer"
            )
        }
    }

    private fun verifyFileSha256(file: File, expectedHex: String): Boolean {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(32 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    digest.update(buf, 0, read)
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
            hex.equals(expectedHex, ignoreCase = true)
        }.getOrDefault(false)
    }

    private companion object {
        const val KEY_DISMISSED_VERSION = "dismissed_version_code"
    }
}
