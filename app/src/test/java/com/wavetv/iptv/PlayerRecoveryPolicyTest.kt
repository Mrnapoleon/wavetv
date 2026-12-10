package com.wavetv.iptv

import com.wavetv.iptv.network.StreamMirrorResolver
import com.wavetv.iptv.player.PlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerRecoveryPolicyTest {

    @Test
    fun playerRecreatesOnSwitchAfterStallErrorRetryOrLongBuffering() {
        assertEquals(10_000L, PlayerController.BUFFERING_STALL_TIMEOUT_MS)

        // Clean healthy switch does not need full ExoPlayer tear-down
        assertFalse(
            PlayerController.shouldRecreatePlayerOnSwitch(
                consecutiveStalls = 0,
                retryAttempt = 0,
                hasError = false,
                bufferingElapsedMs = 0L
            )
        )
        assertFalse(
            PlayerController.shouldRecreatePlayerOnSwitch(
                consecutiveStalls = 0,
                retryAttempt = 0,
                hasError = false,
                bufferingElapsedMs = 1500L
            )
        )

        // Any prior stall, reconnect attempt, error, or >= 4s hung buffering forces fresh ExoPlayer + codecs
        assertTrue(
            PlayerController.shouldRecreatePlayerOnSwitch(
                consecutiveStalls = 1,
                retryAttempt = 0,
                hasError = false,
                bufferingElapsedMs = 0L
            )
        )
        assertTrue(
            PlayerController.shouldRecreatePlayerOnSwitch(
                consecutiveStalls = 0,
                retryAttempt = 1,
                hasError = false,
                bufferingElapsedMs = 0L
            )
        )
        assertTrue(
            PlayerController.shouldRecreatePlayerOnSwitch(
                consecutiveStalls = 0,
                retryAttempt = 0,
                hasError = true,
                bufferingElapsedMs = 0L
            )
        )
        assertTrue(
            PlayerController.shouldRecreatePlayerOnSwitch(
                consecutiveStalls = 0,
                retryAttempt = 0,
                hasError = false,
                bufferingElapsedMs = 4000L
            )
        )
    }

    @Test
    fun streamMirrorResolverBuildsSingleCandidateWithoutHardcodedProviderMirrors() {
        val original = "http://primary.example.com/live/u/p/123.ts"
        assertEquals(listOf(original), StreamMirrorResolver.buildCandidateUrls(original))

        assertTrue(StreamMirrorResolver.MIRROR_HOSTS.isEmpty())
        assertTrue(StreamMirrorResolver.CURATED_PRESET_HOSTS.isEmpty())
        assertEquals("", StreamMirrorResolver.DEFAULT_CURATED_HOST)

        // Preserves URL even when preferredHost is supplied in public build without mirror presets
        val unrelated = "https://example.com/live/stream.m3u8"
        assertEquals(listOf(unrelated), StreamMirrorResolver.buildCandidateUrls(unrelated, preferredHost = "cdn.example.com"))
    }

    @Test
    fun streamMirrorResolverRewritesXtreamCredentialsAndLeavesStaticUrlsUntouched() {
        val original = "http://old.example.com/live/olduser/oldpass/325051.ts"

        assertEquals(
            "http://stream.example.com/live/newuser/newpass/325051.ts",
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = original,
                targetHost = "stream.example.com",
                targetUsername = "newuser",
                targetPassword = "newpass"
            )
        )

        // Blank targetHost keeps the original host while rewriting credentials
        assertEquals(
            "http://old.example.com/live/newuser/newpass/325051.ts",
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = original,
                targetHost = "",
                targetUsername = "newuser",
                targetPassword = "newpass"
            )
        )

        // Blank credentials leave URL unchanged
        assertEquals(
            original,
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = original,
                targetHost = "stream.example.com",
                targetUsername = "",
                targetPassword = "newpass"
            )
        )

        // Placeholder curated host + login sentinel rewrites cleanly to any user Xtream host + port
        val placeholderUrl =
            "http://${StreamMirrorResolver.PLACEHOLDER_CURATED_HOST}/live/${StreamMirrorResolver.MISSING_CREDENTIAL_SENTINEL}/${StreamMirrorResolver.MISSING_CREDENTIAL_SENTINEL}/325051.ts"
        assertEquals(
            "http://myprovider.example.com:8080/live/alice/secret/325051.ts",
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = placeholderUrl,
                targetHost = "myprovider.example.com:8080",
                targetUsername = "alice",
                targetPassword = "secret"
            )
        )

        // Non-Xtream static URLs stay untouched
        val staticUrl = "https://cdn.example.com/static/1.ts"
        assertEquals(
            staticUrl,
            StreamMirrorResolver.rewriteKnownMirrorCredentials(staticUrl, "stream.example.com", "newuser", "newpass")
        )

        // Full URL pasted into targetHost normalizes cleanly without double scheme
        assertEquals(
            "http://edge.example.com/live/newuser/newpass/325051.ts",
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = original,
                targetHost = "https://edge.example.com/",
                targetUsername = "newuser",
                targetPassword = "newpass"
            )
        )
    }

    @Test
    fun streamMirrorResolverNormalizesHostInputAndResolvesCredentialPrecedence() {
        assertEquals("", StreamMirrorResolver.normalizeHostInput("   "))
        assertEquals("stream.example.com", StreamMirrorResolver.normalizeHostInput("stream.example.com"))
        assertEquals("stream.example.com", StreamMirrorResolver.normalizeHostInput("http://Stream.Example.COM/"))
        assertEquals("edge.example.com", StreamMirrorResolver.normalizeHostInput("https://edge.example.com:443/live/a"))
        assertEquals("edge.example.com", StreamMirrorResolver.normalizeHostInput("http://edge.example.com:80/get.php"))
        assertEquals("edge.example.com:8080", StreamMirrorResolver.normalizeHostInput("http://edge.example.com:8080/live"))

        // Custom override beats build default
        val customWins = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = "http://edge.example.com/",
            customUsername = "customuser",
            customPassword = "secret",
            buildHost = "stream.example.com",
            buildUsername = "builduser",
            buildPassword = "buildpass"
        )
        assertEquals(StreamMirrorResolver.CredentialSource.CUSTOM_OVERRIDE, customWins.source)
        assertEquals("edge.example.com", customWins.host)
        assertEquals("customuser", customWins.username)
        assertEquals("secret", customWins.password)

        // Partial custom override falls back to build default
        val partialCustom = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = "edge.example.com",
            customUsername = "customuser",
            customPassword = "",
            buildHost = "stream.example.com",
            buildUsername = "builduser",
            buildPassword = "buildpass"
        )
        assertEquals(StreamMirrorResolver.CredentialSource.BUILD_DEFAULT, partialCustom.source)
        assertEquals("stream.example.com", partialCustom.host)
        assertEquals("builduser", partialCustom.username)

        // Blank custom and blank build default requires explicit user login
        val accountRequired = StreamMirrorResolver.resolveEffectiveCredentials(
            customHost = "",
            customUsername = "",
            customPassword = "",
            buildHost = "",
            buildUsername = "",
            buildPassword = ""
        )
        assertEquals(StreamMirrorResolver.CredentialSource.ACCOUNT_REQUIRED, accountRequired.source)
        assertEquals(StreamMirrorResolver.DEFAULT_CURATED_HOST, accountRequired.host)
        assertEquals("", accountRequired.username)
        assertFalse(accountRequired.hasCredentials)
        assertTrue(customWins.hasCredentials)

        // Stripping embedded playlist credentials replaces host & creds with placeholders while keeping stream key intact
        val rawEmbedded = "http://old.example.com/live/olduser/oldpass/325051.ts"
        val stripped = StreamMirrorResolver.stripKnownMirrorCredentials(rawEmbedded)
        assertEquals(
            "http://${StreamMirrorResolver.PLACEHOLDER_CURATED_HOST}/live/${StreamMirrorResolver.MISSING_CREDENTIAL_SENTINEL}/${StreamMirrorResolver.MISSING_CREDENTIAL_SENTINEL}/325051.ts",
            stripped
        )
        assertTrue(StreamMirrorResolver.isMissingCredentialsUrl(stripped))
        assertTrue(StreamMirrorResolver.isMissingCredentialsUrl("http://${StreamMirrorResolver.PLACEHOLDER_CURATED_HOST}/live/u/p/325051.ts"))
        assertFalse(StreamMirrorResolver.isMissingCredentialsUrl(rawEmbedded))
        assertEquals(
            "https://example.com/custom/channel.m3u8",
            StreamMirrorResolver.stripKnownMirrorCredentials("https://example.com/custom/channel.m3u8")
        )
        assertEquals(
            "http://edge.example.com/live/alice/pass123/325051.ts",
            StreamMirrorResolver.rewriteKnownMirrorCredentials(
                url = stripped,
                targetHost = "edge.example.com",
                targetUsername = "alice",
                targetPassword = "pass123"
            )
        )

        // Credential- & host-agnostic stream key stays stable across stripped, embedded, and custom URLs
        assertEquals(
            "live/325051",
            StreamMirrorResolver.stableStreamKey(stripped)
        )
        assertEquals(
            "live/325051",
            StreamMirrorResolver.stableStreamKey("http://old.example.com/live/olduser/oldpass/325051.ts")
        )
        assertEquals(
            "live/325051",
            StreamMirrorResolver.stableStreamKey("http://edge.example.com/live/newuser/newpass/325051.m3u8?token=1")
        )
        assertEquals(
            "https://example.com/custom/channel.m3u8",
            StreamMirrorResolver.stableStreamKey("https://example.com/custom/channel.m3u8")
        )
    }
}
