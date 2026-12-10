package com.wavetv.iptv

import com.wavetv.iptv.update.OtaUpdatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OtaUpdatePolicyTest {

    private val validSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun parseManifestParsesValidJsonAndNormalizesFields() {
        val raw = """
            {
              "track": "Public",
              "versionCode": 44,
              "versionName": "1.20.13",
              "apkUrl": "https://github.com/Mrnapoleon/wavetv/releases/download/v1.20.13/WaveTV-v1.20.13.apk",
              "sha256": "${validSha.uppercase()}",
              "sizeBytes": 21247566,
              "releaseNotes": "Added in-app OTA updates.",
              "publishedAt": "2026-12-10T12:00:00Z"
            }
        """.trimIndent()

        val manifest = OtaUpdatePolicy.parseManifest(raw)
        assertEquals("public", manifest.track)
        assertEquals(44, manifest.versionCode)
        assertEquals("1.20.13", manifest.versionName)
        assertEquals(
            "https://github.com/Mrnapoleon/wavetv/releases/download/v1.20.13/WaveTV-v1.20.13.apk",
            manifest.apkUrl
        )
        assertEquals(validSha, manifest.sha256)
        assertEquals(21247566L, manifest.sizeBytes)
        assertEquals("Added in-app OTA updates.", manifest.releaseNotes)
        assertEquals("2026-12-10T12:00:00Z", manifest.publishedAt)
    }

    @Test
    fun parseManifestRejectsMissingOrInvalidFields() {
        val cases = listOf(
            // versionCode = 0
            """{"versionCode":0,"versionName":"1.20.13","apkUrl":"https://a.test/x.apk","sha256":"$validSha"}""",
            // blank versionName
            """{"versionCode":44,"versionName":"","apkUrl":"https://a.test/x.apk","sha256":"$validSha"}""",
            // blank apkUrl
            """{"versionCode":44,"versionName":"1.20.13","apkUrl":"","sha256":"$validSha"}""",
            // invalid sha256 (too short / non-hex)
            """{"versionCode":44,"versionName":"1.20.13","apkUrl":"https://a.test/x.apk","sha256":"abc123"}""",
            """{"versionCode":44,"versionName":"1.20.13","apkUrl":"https://a.test/x.apk","sha256":"zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"}"""
        )

        for (badJson in cases) {
            try {
                OtaUpdatePolicy.parseManifest(badJson)
                fail("Expected parseManifest to reject invalid manifest: $badJson")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun isUpdateAvailableComparesVersionCodeStrictly() {
        val manifest = OtaUpdatePolicy.parseManifest(
            """{"versionCode":44,"versionName":"1.20.13","apkUrl":"https://updates.example.com/wavetv/ota/public/WaveTV-v1.20.13.apk","sha256":"$validSha"}"""
        )
        assertTrue(OtaUpdatePolicy.isUpdateAvailable(43, manifest))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(44, manifest))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(45, manifest))
    }

    @Test
    fun isAllowedApkUrlEnforcesSameHostOrGitHubReleasesAndHttpsApkSuffix() {
        val manifestUrl = "https://updates.example.com/wavetv/ota/public/latest.json"

        assertTrue(
            OtaUpdatePolicy.isAllowedApkUrl(
                manifestUrl,
                "https://updates.example.com/wavetv/ota/public/WaveTV-v1.20.13.apk"
            )
        )
        // Mismatched host must be rejected
        assertFalse(
            OtaUpdatePolicy.isAllowedApkUrl(
                manifestUrl,
                "https://evil.example.com/WaveTV-v1.20.13.apk"
            )
        )
        // Cleartext HTTP on public host must be rejected
        assertFalse(
            OtaUpdatePolicy.isAllowedApkUrl(
                manifestUrl,
                "http://updates.example.com/wavetv/ota/public/WaveTV-v1.20.13.apk"
            )
        )
        // Non-APK path must be rejected
        assertFalse(
            OtaUpdatePolicy.isAllowedApkUrl(
                manifestUrl,
                "https://updates.example.com/wavetv/ota/public/latest.json"
            )
        )
        // GitHub Releases OTA manifest on raw.githubusercontent.com allows GitHub release hosts
        val githubManifestUrl = "https://raw.githubusercontent.com/Mrnapoleon/wavetv/main/ota/latest.json"
        assertTrue(
            OtaUpdatePolicy.isAllowedApkUrl(
                githubManifestUrl,
                "https://github.com/Mrnapoleon/wavetv/releases/download/v1.20.13/WaveTV-v1.20.13.apk"
            )
        )
        assertTrue(
            OtaUpdatePolicy.isAllowedApkUrl(
                githubManifestUrl,
                "https://objects.githubusercontent.com/github-production-release-asset-2e65be/WaveTV-v1.20.13.apk"
            )
        )
        assertTrue(
            OtaUpdatePolicy.isAllowedApkUrl(
                githubManifestUrl,
                "https://release-assets.githubusercontent.com/assets/WaveTV-v1.20.13.apk"
            )
        )
        assertFalse(
            OtaUpdatePolicy.isAllowedApkUrl(
                githubManifestUrl,
                "https://evil.example.com/WaveTV-v1.20.13.apk"
            )
        )
        assertFalse(
            OtaUpdatePolicy.isAllowedApkUrl(
                githubManifestUrl,
                "http://github.com/Mrnapoleon/wavetv/releases/download/v1.20.13/WaveTV-v1.20.13.apk"
            )
        )
        // Private RFC1918 LAN HTTP allowed if manifest itself is on that LAN IP
        assertTrue(
            OtaUpdatePolicy.isAllowedApkUrl(
                "http://192.168.10.50:8789/ota/public/latest.json",
                "http://192.168.10.50:8789/ota/public/WaveTV-v1.20.13.apk"
            )
        )
    }

    @Test
    fun shouldAttachAuthTokenMatchesManifestHostOnly() {
        val manifestUrl = "https://updates.example.com/wavetv/ota/public/latest.json"
        assertTrue(
            OtaUpdatePolicy.shouldAttachAuthToken(
                "https://updates.example.com/wavetv/ota/public/WaveTV-v1.20.13.apk",
                manifestUrl,
                "secret-token"
            )
        )
        assertFalse(
            OtaUpdatePolicy.shouldAttachAuthToken(
                "https://other.example.com/WaveTV.apk",
                manifestUrl,
                "secret-token"
            )
        )
        assertFalse(
            OtaUpdatePolicy.shouldAttachAuthToken(
                manifestUrl,
                manifestUrl,
                ""
            )
        )
    }

    @Test
    fun formatBytesFormatsHumanReadableSizes() {
        assertEquals("0 B", OtaUpdatePolicy.formatBytes(0L))
        assertEquals("512 B", OtaUpdatePolicy.formatBytes(512L))
        assertEquals("2.0 KB", OtaUpdatePolicy.formatBytes(2048L))
        assertEquals("20.3 MB", OtaUpdatePolicy.formatBytes(21_286_093L))
    }
}
