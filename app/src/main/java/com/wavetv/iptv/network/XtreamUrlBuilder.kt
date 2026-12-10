package com.wavetv.iptv.network

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

data class XtreamCredentials(
    val serverUrl: String,
    val username: String,
    val password: String,
    val outputFormat: String = "ts"
)

object XtreamUrlBuilder {

    private val ENDPOINT_SUFFIX_REGEX = Regex(
        "/(get|xmltv|player_api)\\.php(\\?.*)?$",
        RegexOption.IGNORE_CASE
    )
    private val PASSWORD_QUERY_REGEX = Regex("([?&]password=)[^&]*", RegexOption.IGNORE_CASE)
    private val PASSWORD_PATH_REGEX = Regex("(/(?:live|movie|series)/[^/]+/)[^/]+(/)", RegexOption.IGNORE_CASE)

    fun normalizeServerUrl(rawServer: String): String {
        val trimmed = rawServer.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
        val withoutEndpoint = withScheme.replace(ENDPOINT_SUFFIX_REGEX, "")
        return withoutEndpoint.trimEnd('/')
    }

    fun buildM3uUrl(
        serverUrl: String,
        username: String,
        password: String,
        outputFormat: String = "ts"
    ): String {
        val base = normalizeServerUrl(serverUrl)
        val encUser = URLEncoder.encode(username.trim(), Charsets.UTF_8.name())
        val encPass = URLEncoder.encode(password.trim(), Charsets.UTF_8.name())
        val fmt = if (outputFormat.equals("m3u8", ignoreCase = true)) "m3u8" else "ts"
        return "$base/get.php?username=$encUser&password=$encPass&type=m3u_plus&output=$fmt"
    }

    fun buildEpgUrl(
        serverUrl: String,
        username: String,
        password: String
    ): String {
        val base = normalizeServerUrl(serverUrl)
        val encUser = URLEncoder.encode(username.trim(), Charsets.UTF_8.name())
        val encPass = URLEncoder.encode(password.trim(), Charsets.UTF_8.name())
        return "$base/xmltv.php?username=$encUser&password=$encPass"
    }

    fun buildPlayerApiUrl(
        serverUrl: String,
        username: String,
        password: String
    ): String {
        val base = normalizeServerUrl(serverUrl)
        val encUser = URLEncoder.encode(username.trim(), Charsets.UTF_8.name())
        val encPass = URLEncoder.encode(password.trim(), Charsets.UTF_8.name())
        return "$base/player_api.php?username=$encUser&password=$encPass"
    }

    fun parseXtreamM3uUrl(m3uUrl: String): XtreamCredentials? {
        val trimmed = m3uUrl.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val path = uri.path ?: return null
        if (!path.lowercase(Locale.US).endsWith("/get.php")) return null

        val rawQuery = uri.rawQuery ?: return null
        val params = HashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val parts = pair.split('=', limit = 2)
            val key = URLDecoder.decode(parts[0], Charsets.UTF_8.name()).lowercase(Locale.US)
            val value = if (parts.size > 1) URLDecoder.decode(parts[1], Charsets.UTF_8.name()) else ""
            params[key] = value
        }

        val username = params["username"]?.trim().orEmpty()
        val password = params["password"]?.trim().orEmpty()
        if (username.isEmpty() || password.isEmpty()) return null

        val basePath = path.substring(0, path.length - "/get.php".length).trimEnd('/')
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        val serverUrl = "$scheme://$host$portPart$basePath"
        val outputFormat = if (params["output"].equals("m3u8", ignoreCase = true)) "m3u8" else "ts"

        return XtreamCredentials(
            serverUrl = serverUrl,
            username = username,
            password = password,
            outputFormat = outputFormat
        )
    }

    fun redactPasswordForDisplay(url: String): String {
        return url
            .replace(PASSWORD_QUERY_REGEX, "$1••••••")
            .replace(PASSWORD_PATH_REGEX, "$1••••••$2")
    }
}
