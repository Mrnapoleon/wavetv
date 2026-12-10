package com.wavetv.iptv

import com.wavetv.iptv.player.PlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorClassifierTest {

    private fun classify(code: Int?, msg: String? = null, network: Boolean = false) =
        PlayerController.classifyPlaybackError(code, msg, network)

    @Test
    fun connectionLimitCodesAreNotRetryable() {
        listOf(460, 429).forEach { code ->
            val info = classify(code)
            assertEquals(PlayerController.CONNECTION_LIMIT_MESSAGE, info.userMessage)
            assertFalse(info.retryable)
        }
    }

    @Test
    fun authFailuresAreNotRetryable() {
        listOf(401, 403).forEach { code ->
            val info = classify(code)
            assertEquals(PlayerController.ACCOUNT_REJECTED_MESSAGE, info.userMessage)
            assertFalse(info.retryable)
        }
    }

    @Test
    fun missingChannelIsOffline() {
        listOf(404, 410).forEach { code ->
            val info = classify(code)
            assertEquals(PlayerController.CHANNEL_OFFLINE_MESSAGE, info.userMessage)
            assertFalse(info.retryable)
        }
    }

    @Test
    fun serverErrorsAreRetryable() {
        listOf(500, 502, 503, 504, 599).forEach { code ->
            val info = classify(code)
            assertEquals(PlayerController.SERVER_ERROR_MESSAGE, info.userMessage)
            assertTrue(info.retryable)
        }
    }

    @Test
    fun networkFailuresAreRetryable() {
        val flagged = classify(null, null, network = true)
        assertEquals(PlayerController.NETWORK_ERROR_MESSAGE, flagged.userMessage)
        assertTrue(flagged.retryable)

        listOf(
            "timeout",
            "Read timed out",
            "Unable to resolve host \"example.com\": No address associated with hostname",
            "failed to connect to /1.2.3.4 (port 80)"
        ).forEach { msg ->
            val info = classify(null, msg)
            assertEquals(msg, PlayerController.NETWORK_ERROR_MESSAGE, info.userMessage)
            assertTrue(info.retryable)
        }
    }

    @Test
    fun unknownErrorsFallBackToGenericRetryable() {
        listOf(classify(null), classify(418), classify(null, "Source error"), classify(302)).forEach { info ->
            assertEquals(PlayerController.GENERIC_ERROR_MESSAGE, info.userMessage)
            assertTrue(info.retryable)
        }
    }

    @Test
    fun responseCodeIsParsedFromMessageWhenCodeMissing() {
        val info = classify(null, "Response code: 460")
        assertEquals(PlayerController.CONNECTION_LIMIT_MESSAGE, info.userMessage)
        assertFalse(info.retryable)
    }

    @Test
    fun httpCodeWinsOverNetworkHints() {
        val info = classify(403, "timeout", network = true)
        assertEquals(PlayerController.ACCOUNT_REJECTED_MESSAGE, info.userMessage)
        assertFalse(info.retryable)
    }

    @Test
    fun messagesNeverLeakRawExoPlayerText() {
        val raw = "Server returned 4XX Client Error, but not one of 40{0,1,3,4}"
        val info = classify(null, raw)
        assertFalse(info.userMessage.contains("4XX"))
        assertFalse(info.userMessage.contains("Unable"))
    }

    @Test
    fun reconnectStatusUsesRetryCountAndNoHost() {
        val text = PlayerController.reconnectStatusText(2)
        assertEquals("Reconnecting… (attempt 2 of ${PlayerController.MAX_RETRY_ATTEMPTS})", text)
        assertFalse(text.contains("."))
    }

    @Test
    fun terminalMessageDropsRetryingSuffix() {
        assertEquals(
            "The IPTV server is having problems.",
            PlayerController.terminalMessageFor(PlayerController.SERVER_ERROR_MESSAGE)
        )
        assertEquals(
            PlayerController.GENERIC_ERROR_MESSAGE,
            PlayerController.terminalMessageFor(PlayerController.GENERIC_ERROR_MESSAGE)
        )
    }
}
