package com.wavetv.iptv.drive

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object PkceOAuthHelper {

    const val DEFAULT_REDIRECT_URI = "http://127.0.0.1:8787/oauth/callback"
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/userinfo.email"
    private const val AUTH_BASE = "https://accounts.google.com/o/oauth2/v2/auth"

    fun generateCodeVerifier(): String {
        val random = SecureRandom()
        val bytes = ByteArray(48)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun generateCodeChallengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun buildAuthorizationUrl(
        clientId: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
        codeChallenge: String,
        state: String
    ): String {
        val params = listOf(
            "client_id" to clientId.trim(),
            "redirect_uri" to redirectUri.trim(),
            "response_type" to "code",
            "scope" to SCOPE,
            "access_type" to "offline",
            "prompt" to "consent",
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "state" to state
        )
        val query = params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$AUTH_BASE?$query"
    }

    fun extractAuthorizationCode(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains("code=")) {
            return try {
                val query = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                    URI(trimmed).rawQuery ?: trimmed.substringAfter("?", "")
                } else {
                    trimmed.substringAfter("?", trimmed)
                }
                for (pair in query.split("&")) {
                    val idx = pair.indexOf('=')
                    if (idx > 0) {
                        val key = pair.substring(0, idx)
                        if (key == "code") {
                            val rawVal = pair.substring(idx + 1)
                            val decoded = URLDecoder.decode(rawVal, "UTF-8").trim()
                            return decoded.takeIf { it.isNotBlank() }
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
        if (trimmed.startsWith("http://", true) ||
            trimmed.startsWith("https://", true) ||
            trimmed.contains("error=") ||
            trimmed.contains('?')
        ) {
            return null
        }
        return if (!trimmed.contains(' ') && !trimmed.contains('\n')) trimmed else null
    }
}
