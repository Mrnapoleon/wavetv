package com.wavetv.iptv

import com.wavetv.iptv.drive.DevicePollResult
import com.wavetv.iptv.drive.DriveRecordingItem
import com.wavetv.iptv.drive.GoogleDriveClient
import com.wavetv.iptv.drive.GoogleDriveResumableUploader
import com.wavetv.iptv.drive.PkceOAuthHelper
import com.wavetv.iptv.dvr.DvrRetentionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class GoogleDriveDvrTest {

    @Test
    fun pkceChallengeAndAuthCodeExtractionWorkForUrlsAndRawCodes() {
        val verifier = PkceOAuthHelper.generateCodeVerifier()
        assertTrue(verifier.length in 43..128)

        // Known RFC 7636 test vector
        val knownVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val knownChallenge = PkceOAuthHelper.generateCodeChallengeS256(knownVerifier)
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", knownChallenge)

        val authUrl = PkceOAuthHelper.buildAuthorizationUrl(
            clientId = "12345.apps.googleusercontent.com",
            codeChallenge = knownChallenge,
            state = "xyz"
        )
        assertTrue(authUrl.contains("access_type=offline"))
        assertTrue(authUrl.contains("prompt=consent"))
        assertTrue(authUrl.contains("code_challenge_method=S256"))

        val redirectUrl = "http://127.0.0.1:8787/oauth/callback?state=xyz&code=4%2F0AfJohXmTestCode_123&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file"
        assertEquals("4/0AfJohXmTestCode_123", PkceOAuthHelper.extractAuthorizationCode(redirectUrl))
        assertEquals("4/0AfRawCode999", PkceOAuthHelper.extractAuthorizationCode("  4/0AfRawCode999  "))
        assertNull(PkceOAuthHelper.extractAuthorizationCode("http://127.0.0.1:8787/oauth/callback?error=access_denied"))
    }

    @Test
    fun resumableContentRangeAndFilenameHelpersFormatAccurately() {
        assertEquals(2 * 1024 * 1024, GoogleDriveResumableUploader.CHUNK_SIZE_BYTES)
        assertEquals(0, GoogleDriveResumableUploader.CHUNK_SIZE_BYTES % (256 * 1024))

        assertEquals(
            "bytes 0-8388607/*",
            GoogleDriveResumableUploader.formatIntermediateContentRange(0L, 8_388_608)
        )
        assertEquals(
            "bytes 8388608-9437183/9437184",
            GoogleDriveResumableUploader.formatFinalContentRange(8_388_608L, 1_048_576)
        )
        assertEquals(
            "bytes */8388608",
            GoogleDriveResumableUploader.formatFinalContentRange(8_388_608L, 0)
        )

        assertEquals(8_388_608L, GoogleDriveResumableUploader.parseResumableAckOffset("bytes=0-8388607"))
        assertNull(GoogleDriveResumableUploader.parseResumableAckOffset(null))

        val ts = ZonedDateTime.of(2026, 11, 24, 19, 30, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val fileName = GoogleDriveResumableUploader.buildSafeDriveFilename(
            channelName = "NBC 7 / San Diego",
            programTitle = "Evening News: Live?",
            startMs = ts,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(fileName)
        assertEquals("NBC 7 San Diego - Evening News Live (2026-11-24 19-30).ts", fileName)
    }

    @Test
    fun deviceCodeResponseParsingAndPollErrorClassificationWork() {
        assertEquals("email https://www.googleapis.com/auth/drive.file", GoogleDriveClient.DEVICE_SCOPE)

        val rawJson = """
            {
              "device_code": "dev_code_abc",
              "user_code": "WTVX-1234",
              "verification_url": "https://www.google.com/device",
              "expires_in": 1800,
              "interval": 5
            }
        """.trimIndent()
        val parsed = GoogleDriveClient.parseDeviceCodeResponse(
            body = rawJson,
            clientId = "tv-client-123",
            clientSecret = "tv-secret-xyz",
            nowMs = 1_000_000L
        )
        assertEquals("dev_code_abc", parsed.deviceCode)
        assertEquals("WTVX-1234", parsed.userCode)
        assertEquals("https://www.google.com/device", parsed.verificationUrl)
        assertEquals(1800, parsed.expiresInSec)
        assertEquals(5, parsed.intervalSec)
        assertEquals(2_800_000L, parsed.expiresAtMs)

        // Falls back to verification_uri and enforces minimum interval >= 5
        val fallbackJson = """
            {
              "device_code": "d2",
              "user_code": "ABCD-EFGH",
              "verification_uri": "https://google.com/device",
              "expires_in": 600,
              "interval": 2
            }
        """.trimIndent()
        val parsedFallback = GoogleDriveClient.parseDeviceCodeResponse(fallbackJson, "c", "s", 0L)
        assertEquals("https://google.com/device", parsedFallback.verificationUrl)
        assertEquals(5, parsedFallback.intervalSec)

        assertTrue(GoogleDriveClient.classifyDevicePollError("authorization_pending") is DevicePollResult.Pending)
        assertTrue(GoogleDriveClient.classifyDevicePollError("slow_down") is DevicePollResult.SlowDown)
        assertTrue(GoogleDriveClient.classifyDevicePollError("access_denied", "Denied") is DevicePollResult.Denied)
        assertTrue(GoogleDriveClient.classifyDevicePollError("expired_token", "Expired") is DevicePollResult.Expired)
        assertTrue(GoogleDriveClient.classifyDevicePollError("invalid_client", "Bad client") is DevicePollResult.Error)
    }

    @Test
    fun dvrRetentionPolicySelectsOldestRecordingsToOverwriteWithinHourCap() {
        fun rec(id: String, createdIso: String, durSec: Long, sizeBytes: Long = 0L) = DriveRecordingItem(
            fileId = id,
            fileName = "$id.ts",
            sizeBytes = sizeBytes,
            createdTimeIso = createdIso,
            description = "",
            channelName = "NBC",
            programTitle = id,
            durationSec = durSec
        )

        val fourHours = 4L * 3600L
        val items = listOf(
            rec("new_1", "2026-11-24T20:00:00Z", fourHours),
            rec("old_1", "2026-11-24T10:00:00Z", fourHours),
            rec("mid_1", "2026-11-24T15:00:00Z", fourHours)
        )

        // Under cap when cap is 20h
        assertTrue(DvrRetentionPolicy.selectOldestToDelete(items, maxRetentionHours = 20).isEmpty())

        // Unlimited cap (0) never deletes
        assertTrue(DvrRetentionPolicy.selectOldestToDelete(items, maxRetentionHours = 0).isEmpty())

        // 10h cap with 12h total deletes only oldest (old_1 -> leaves 8h <= 10h)
        val toDelete = DvrRetentionPolicy.selectOldestToDelete(items, maxRetentionHours = 10)
        assertEquals(listOf("old_1"), toDelete.map { it.fileId })

        // Protect newest file explicitly even if total still tight
        val deleteWithReserve = DvrRetentionPolicy.selectOldestToDelete(
            recordings = listOf(
                rec("old_a", "2026-11-24T08:00:00Z", 5L * 3600L),
                rec("old_b", "2026-11-24T13:00:00Z", 4L * 3600L),
                rec("newest", "2026-11-24T21:00:00Z", 3L * 3600L)
            ),
            maxRetentionHours = 10,
            protectedFileIds = setOf("newest")
        )
        assertEquals(listOf("old_a"), deleteWithReserve.map { it.fileId })

        // Size fallback when durationSec == 0 (~500 KB/sec -> 180_000_000 bytes = 360 sec)
        val noDuration = rec("nodur", "2026-11-24T09:00:00Z", durSec = 0L, sizeBytes = 180_000_000L)
        assertEquals(360L, DvrRetentionPolicy.effectiveDurationSec(noDuration))

        assertEquals("0m", DvrRetentionPolicy.formatDurationCompact(0L))
        assertEquals("45m", DvrRetentionPolicy.formatDurationCompact(45L * 60L))
        assertEquals("2h", DvrRetentionPolicy.formatDurationCompact(2L * 3600L))
        assertEquals("2h 15m", DvrRetentionPolicy.formatDurationCompact(2L * 3600L + 15L * 60L))
    }

    @Test
    fun adaptiveUploadPacingCapsRateDuringLivePlaybackAndUncapsWhenIdleOrFinalizing() {
        assertEquals(
            Long.MAX_VALUE,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 700_000L,
                queuedChunks = 0,
                isPlaybackActive = false,
                isFinalizing = false
            )
        )
        assertEquals(
            Long.MAX_VALUE,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 700_000L,
                queuedChunks = 0,
                isPlaybackActive = true,
                isFinalizing = true
            )
        )
        assertEquals(
            750_000L,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 600_000L,
                queuedChunks = 1,
                isPlaybackActive = true,
                isFinalizing = false
            )
        )
        assertEquals(
            1_150_000L,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 1_000_000L,
                queuedChunks = 1,
                isPlaybackActive = true,
                isFinalizing = false
            )
        )
        assertEquals(
            1_400_000L,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 2_000_000L,
                queuedChunks = 1,
                isPlaybackActive = true,
                isFinalizing = false
            )
        )
        assertEquals(
            1_740_000L,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 1_200_000L,
                queuedChunks = 4,
                isPlaybackActive = true,
                isFinalizing = false
            )
        )
        assertEquals(
            3_500_000L,
            GoogleDriveResumableUploader.computeTargetUploadBytesPerSec(
                recordingBytesPerSec = 1_200_000L,
                queuedChunks = 6,
                isPlaybackActive = true,
                isFinalizing = false
            )
        )
    }
}
