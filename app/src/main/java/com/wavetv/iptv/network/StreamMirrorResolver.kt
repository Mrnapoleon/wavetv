package com.wavetv.iptv.network

import java.net.URI
import java.util.Locale

/**
 * Resolves Xtream/IPTV host + credential state and optional failover mirror candidates
 * cleanly without hardcoding provider hostnames or secrets.
 */
object StreamMirrorResolver {

    const val PLACEHOLDER_CURATED_HOST = "wavetv-host-required.invalid"
    private const val LEGACY_PLACEHOLDER_HOST = "__wavetv_host_required__"
    const val DEFAULT_CURATED_HOST = ""
    const val MISSING_CREDENTIAL_SENTINEL = "__wavetv_login_required__"

    enum class CredentialSource {
        CUSTOM_OVERRIDE,
        BUILD_DEFAULT,
        ACCOUNT_REQUIRED
    }

    data class EffectiveStreamCredentials(
        val host: String,
        val username: String,
        val password: String,
        val source: CredentialSource
    ) {
        val hasCredentials: Boolean
            get() = username.isNotBlank() && password.isNotBlank()
    }

    val MIRROR_HOSTS: List<String> = emptyList()

    val CURATED_PRESET_HOSTS: List<String> = emptyList()

    private val mirrorSet: Set<String> = MIRROR_HOSTS.toSet()

    private val XTREAM_PATH_REGEX = Regex(
        "^(https?://)([^/]+)(/(?:live|movie|series)/)([^/]+)/([^/]+)(/.*)$",
        RegexOption.IGNORE_CASE
    )

    private val XTREAM_STREAM_KEY_REGEX = Regex(
        "^https?://[^/]+/(live|movie|series)/[^/]+/[^/]+/([^/?#]+?)(?:\\.[a-z0-9]{2,5})?(?:[?#].*)?$",
        RegexOption.IGNORE_CASE
    )

    /**
     * Credential- and host-agnostic identity for a stream URL, e.g.
     * `http://host/live/user/pass/123.ts` -> `live/123`. Non-Xtream URLs return themselves trimmed.
     * Used to carry favorites/hidden/ids across refreshes when credentials or mirrors change.
     */
    fun stableStreamKey(url: String): String {
        val trimmed = url.trim()
        val m = XTREAM_STREAM_KEY_REGEX.matchEntire(trimmed) ?: return trimmed
        return "${m.groupValues[1].lowercase(Locale.US)}/${m.groupValues[2]}"
    }

    fun extractHost(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val fromUri = runCatching {
            URI(trimmed).host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
        }.getOrNull()
        if (fromUri != null) return fromUri
        val hostPort = trimmed.substringAfter("://", "")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
            .trim()
            .lowercase(Locale.US)
        val bare = if (hostPort.contains(':') && !hostPort.endsWith("]")) hostPort.substringBefore(':') else hostPort
        return bare.takeIf { it.isNotBlank() }
    }

    fun isKnownMirrorUrl(url: String): Boolean {
        val host = extractHost(url) ?: return false
        return host in mirrorSet
    }

    fun replaceHost(url: String, newHost: String): String {
        val trimmed = url.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return trimmed
        val afterScheme = schemeEnd + 3
        val authEnd = listOf(
            trimmed.indexOf('/', afterScheme),
            trimmed.indexOf('?', afterScheme),
            trimmed.indexOf('#', afterScheme)
        ).filter { it >= 0 }.minOrNull() ?: trimmed.length

        val authority = trimmed.substring(afterScheme, authEnd)
        val rest = trimmed.substring(authEnd)
        val atIdx = authority.lastIndexOf('@')
        val userInfo = if (atIdx >= 0) authority.substring(0, atIdx + 1) else ""
        val hostPort = if (atIdx >= 0) authority.substring(atIdx + 1) else authority
        val colonIdx = hostPort.lastIndexOf(':')
        val portPart = if (colonIdx >= 0 && !hostPort.endsWith("]")) hostPort.substring(colonIdx) else ""
        return trimmed.substring(0, afterScheme) + userInfo + newHost.trim() + portPart + rest
    }

    fun normalizeHostInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
        val parsed = runCatching {
            val uri = URI(withScheme)
            val host = uri.host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return@runCatching null
            val port = uri.port
            if (port > 0 && port != 80 && port != 443) "$host:$port" else host
        }.getOrNull()
        if (parsed != null) return parsed
        val bare = trimmed.substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .trim()
            .lowercase(Locale.US)
        return when {
            bare.endsWith(":80") -> bare.removeSuffix(":80")
            bare.endsWith(":443") -> bare.removeSuffix(":443")
            else -> bare
        }
    }

    fun resolveEffectiveCredentials(
        customHost: String,
        customUsername: String,
        customPassword: String,
        buildHost: String,
        buildUsername: String,
        buildPassword: String
    ): EffectiveStreamCredentials {
        val cUser = customUsername.trim()
        val cPass = customPassword.trim()
        if (cUser.isNotEmpty() && cPass.isNotEmpty()) {
            return EffectiveStreamCredentials(
                host = normalizeHostInput(customHost),
                username = cUser,
                password = cPass,
                source = CredentialSource.CUSTOM_OVERRIDE
            )
        }
        val bUser = buildUsername.trim()
        val bPass = buildPassword.trim()
        if (bUser.isNotEmpty() && bPass.isNotEmpty()) {
            return EffectiveStreamCredentials(
                host = normalizeHostInput(buildHost),
                username = bUser,
                password = bPass,
                source = CredentialSource.BUILD_DEFAULT
            )
        }
        return EffectiveStreamCredentials(
            host = normalizeHostInput(customHost)
                .ifBlank { normalizeHostInput(buildHost) },
            username = "",
            password = "",
            source = CredentialSource.ACCOUNT_REQUIRED
        )
    }

    fun isMissingCredentialsUrl(url: String): Boolean {
        val host = extractHost(url)
        return url.contains("/$MISSING_CREDENTIAL_SENTINEL/$MISSING_CREDENTIAL_SENTINEL/") ||
            host == PLACEHOLDER_CURATED_HOST ||
            host == LEGACY_PLACEHOLDER_HOST
    }

    /**
     * Strips any embedded Xtream username/password from curated playlist URLs so fresh
     * installs never auto-stream with a shared account, while keeping host + stream id.
     */
    fun stripKnownMirrorCredentials(
        url: String,
        targetHost: String = PLACEHOLDER_CURATED_HOST
    ): String {
        val trimmed = url.trim()
        val match = XTREAM_PATH_REGEX.matchEntire(trimmed) ?: return url
        val scheme = match.groupValues[1]
        val pathType = match.groupValues[3]
        val tail = match.groupValues[6]
        val normalizedHost = normalizeHostInput(targetHost)
        val host = normalizedHost.ifEmpty { PLACEHOLDER_CURATED_HOST }
        return "$scheme$host$pathType$MISSING_CREDENTIAL_SENTINEL/$MISSING_CREDENTIAL_SENTINEL$tail"
    }

    fun rewriteKnownMirrorCredentials(
        url: String,
        targetHost: String,
        targetUsername: String,
        targetPassword: String
    ): String {
        val user = targetUsername.trim()
        val pass = targetPassword.trim()
        if (user.isEmpty() || pass.isEmpty()) return url
        val trimmed = url.trim()
        val match = XTREAM_PATH_REGEX.matchEntire(trimmed) ?: return url
        val scheme = match.groupValues[1]
        val existingHost = match.groupValues[2]
        val pathType = match.groupValues[3]
        val tail = match.groupValues[6]
        val normalizedHost = normalizeHostInput(targetHost)
        val host = normalizedHost.ifEmpty { existingHost }
        return "$scheme$host$pathType$user/$pass$tail"
    }

    fun buildCandidateUrls(originalUrl: String, preferredHost: String? = null): List<String> {
        val cleanOriginal = originalUrl.trim()
        val origHost = extractHost(cleanOriginal)
        if (origHost == null || origHost !in mirrorSet) {
            return listOf(cleanOriginal)
        }

        val orderedHosts = LinkedHashSet<String>(MIRROR_HOSTS.size)
        val normalizedPref = preferredHost?.trim()?.lowercase(Locale.US)
        if (normalizedPref != null && normalizedPref in mirrorSet) {
            orderedHosts.add(normalizedPref)
        }
        orderedHosts.add(origHost)
        MIRROR_HOSTS.forEach { orderedHosts.add(it) }

        val urls = LinkedHashSet<String>(orderedHosts.size)
        for (host in orderedHosts) {
            if (host == origHost) {
                urls.add(cleanOriginal)
            } else {
                urls.add(replaceHost(cleanOriginal, host))
            }
        }
        return urls.toList()
    }
}
