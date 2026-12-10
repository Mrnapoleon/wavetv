package com.wavetv.iptv.update

import org.json.JSONObject
import java.net.URI
import java.util.Locale

data class OtaManifest(
    val track: String,
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val releaseNotes: String,
    val publishedAt: String
)

/**
 * Pure JVM policy & manifest helpers for self-hosted WaveTV OTA updates.
 */
object OtaUpdatePolicy {

    private val SHA256_REGEX = Regex("^[a-f0-9]{64}$")

    fun parseManifest(jsonText: String): OtaManifest {
        val obj = JSONObject(jsonText)
        val versionCode = obj.optInt("versionCode", 0)
        require(versionCode > 0) { "OTA manifest missing valid versionCode" }

        val versionName = obj.optString("versionName", "").trim()
        require(versionName.isNotEmpty()) { "OTA manifest missing versionName" }

        val apkUrl = obj.optString("apkUrl", "").trim()
        require(apkUrl.isNotEmpty()) { "OTA manifest missing apkUrl" }

        val sha256 = obj.optString("sha256", "").trim().lowercase(Locale.US)
        require(SHA256_REGEX.matches(sha256)) { "OTA manifest missing valid SHA-256 checksum" }

        return OtaManifest(
            track = obj.optString("track", "").trim().lowercase(Locale.US),
            versionCode = versionCode,
            versionName = versionName,
            apkUrl = apkUrl,
            sha256 = sha256,
            sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
            releaseNotes = obj.optString("releaseNotes", "").trim(),
            publishedAt = obj.optString("publishedAt", "").trim()
        )
    }

    fun isUpdateAvailable(currentVersionCode: Int, manifest: OtaManifest): Boolean {
        return manifest.versionCode > currentVersionCode
    }

    private val GITHUB_MANIFEST_HOSTS = setOf(
        "raw.githubusercontent.com",
        "github.com",
        "api.github.com"
    )

    private val GITHUB_APK_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "raw.githubusercontent.com"
    )

    fun isAllowedApkUrl(manifestUrl: String, apkUrl: String): Boolean {
        val manifestUri = runCatching { URI(manifestUrl.trim()) }.getOrNull() ?: return false
        val apkUri = runCatching { URI(apkUrl.trim()) }.getOrNull() ?: return false

        val mHost = manifestUri.host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return false
        val aHost = apkUri.host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return false
        val aScheme = apkUri.scheme?.lowercase(Locale.US).orEmpty()

        val sameHost = mHost == aHost
        val trustedGithubRelease = mHost in GITHUB_MANIFEST_HOSTS && aHost in GITHUB_APK_HOSTS && aScheme == "https"
        if (!sameHost && !trustedGithubRelease) return false

        val schemeAllowed = when (aScheme) {
            "https" -> true
            "http" -> sameHost && isPrivateLanHost(aHost)
            else -> false
        }
        if (!schemeAllowed) return false

        val path = apkUri.path?.lowercase(Locale.US).orEmpty()
        return path.endsWith(".apk")
    }

    fun shouldAttachAuthToken(url: String, manifestUrl: String, token: String): Boolean {
        if (token.isBlank()) return false
        val urlHost = runCatching { URI(url.trim()).host?.lowercase(Locale.US) }.getOrNull()
        val manifestHost = runCatching { URI(manifestUrl.trim()).host?.lowercase(Locale.US) }.getOrNull()
        return !urlHost.isNullOrBlank() && urlHost == manifestHost
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    private fun isPrivateLanHost(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it < 0 || it > 255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 127 && b == 0)
    }
}
