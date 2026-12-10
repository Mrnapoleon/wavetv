package com.wavetv.iptv.data.parser

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

data class M3uHeader(
    val epgUrl: String = "",
    val allEpgUrls: List<String> = emptyList()
)

data class ParsedM3uChannel(
    val channelNumber: Int,
    val name: String,
    val tvgId: String,
    val tvgName: String,
    val logoUrl: String,
    val groupTitle: String,
    val streamUrl: String,
    val userAgentOverride: String
)

data class M3uParseResult(
    val header: M3uHeader,
    val totalChannels: Int
)

object M3uParser {

    fun parse(
        inputStream: InputStream,
        chunkSize: Int = 500,
        onHeader: (M3uHeader) -> Unit = {},
        onChunk: (List<ParsedM3uChannel>) -> Unit
    ): M3uParseResult {
        val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 32 * 1024)
        var header = M3uHeader()
        var headerDispatched = false

        var pendingAttrs: Map<String, String>? = null
        var pendingName: String = ""
        var pendingGroup: String = ""
        var pendingUserAgent: String = ""
        var autoChannelNumber = 1
        var totalChannels = 0

        val buffer = ArrayList<ParsedM3uChannel>(chunkSize)

        reader.useLines { lines ->
            for (rawLine in lines) {
                val line = rawLine.removePrefix("\uFEFF").trim()
                if (line.isEmpty()) continue

                if (line.startsWith("#EXTM3U", ignoreCase = true)) {
                    val attrs = parseAttributes(line.substring(7))
                    val rawTvg = attrs["url-tvg"] ?: attrs["x-tvg-url"] ?: attrs["tvg-url"] ?: ""
                    val urls = rawTvg.split(',')
                        .map { it.trim() }
                        .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
                    header = M3uHeader(
                        epgUrl = urls.firstOrNull().orEmpty(),
                        allEpgUrls = urls
                    )
                    if (!headerDispatched) {
                        headerDispatched = true
                        onHeader(header)
                    }
                    continue
                }

                if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                    if (!headerDispatched) {
                        headerDispatched = true
                        onHeader(header)
                    }
                    val rest = line.substring(8)
                    val commaIdx = findLastUnquotedComma(rest)
                    val metaPart = if (commaIdx >= 0) rest.substring(0, commaIdx) else rest
                    val displayName = if (commaIdx >= 0) rest.substring(commaIdx + 1).trim() else ""

                    val attrs = parseAttributes(metaPart)
                    pendingAttrs = attrs
                    pendingName = displayName.ifBlank { attrs["tvg-name"].orEmpty() }
                    pendingGroup = attrs["group-title"].orEmpty()
                    pendingUserAgent = ""
                    continue
                }

                if (line.startsWith("#EXTGRP:", ignoreCase = true)) {
                    val grp = line.substring(8).trim()
                    if (grp.isNotEmpty() && pendingGroup.isBlank()) {
                        pendingGroup = grp
                    }
                    continue
                }

                if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                    val opt = line.substring(11).trim()
                    if (opt.startsWith("http-user-agent=", ignoreCase = true)) {
                        pendingUserAgent = opt.substring(16).trim().trim('"', '\'')
                    }
                    continue
                }

                if (line.startsWith("#")) {
                    // Other directive/comment (#KODIPROP, #EXT-X-..., etc.)
                    continue
                }

                // Stream URL line
                if (isSupportedStreamUrl(line)) {
                    val attrs = pendingAttrs ?: emptyMap()
                    val chNo = attrs["tvg-chno"]?.toIntOrNull()?.takeIf { it > 0 } ?: autoChannelNumber
                    autoChannelNumber = maxOf(autoChannelNumber + 1, chNo + 1)

                    val resolvedName = pendingName.ifBlank {
                        attrs["tvg-name"]?.takeIf { it.isNotBlank() } ?: "Channel $chNo"
                    }
                    val resolvedGroup = pendingGroup.ifBlank {
                        attrs["group-title"]?.takeIf { it.isNotBlank() } ?: "Uncategorized"
                    }

                    buffer.add(
                        ParsedM3uChannel(
                            channelNumber = chNo,
                            name = resolvedName,
                            tvgId = attrs["tvg-id"].orEmpty().trim(),
                            tvgName = attrs["tvg-name"].orEmpty().trim(),
                            logoUrl = attrs["tvg-logo"].orEmpty().trim(),
                            groupTitle = resolvedGroup.trim(),
                            streamUrl = line,
                            userAgentOverride = pendingUserAgent
                        )
                    )
                    totalChannels++
                    if (buffer.size >= chunkSize) {
                        onChunk(buffer.toList())
                        buffer.clear()
                    }
                }

                pendingAttrs = null
                pendingName = ""
                pendingGroup = ""
                pendingUserAgent = ""
            }
        }

        if (!headerDispatched) {
            onHeader(header)
        }
        if (buffer.isNotEmpty()) {
            onChunk(buffer.toList())
            buffer.clear()
        }

        return M3uParseResult(header = header, totalChannels = totalChannels)
    }

    private fun isSupportedStreamUrl(line: String): Boolean {
        return line.startsWith("http://", ignoreCase = true) ||
            line.startsWith("https://", ignoreCase = true) ||
            line.startsWith("rtsp://", ignoreCase = true) ||
            line.startsWith("rtmp://", ignoreCase = true) ||
            line.startsWith("udp://", ignoreCase = true) ||
            line.startsWith("rtp://", ignoreCase = true)
    }

    internal fun findLastUnquotedComma(text: String): Int {
        var quoteChar: Char? = null
        var lastComma = -1
        for (i in text.indices) {
            val ch = text[i]
            if (quoteChar != null) {
                if (ch == quoteChar) quoteChar = null
            } else {
                when (ch) {
                    '"', '\'' -> quoteChar = ch
                    ',' -> lastComma = i
                }
            }
        }
        return lastComma
    }

    internal fun parseAttributes(input: String): Map<String, String> {
        val result = HashMap<String, String>()
        var i = 0
        val n = input.length
        while (i < n) {
            while (i < n && (input[i].isWhitespace() || input[i] == ',')) i++
            if (i >= n) break

            val keyStart = i
            while (i < n && input[i] != '=' && !input[i].isWhitespace()) i++
            if (i >= n || input[i] != '=') {
                while (i < n && !input[i].isWhitespace()) i++
                continue
            }
            val key = input.substring(keyStart, i).trim().lowercase()
            i++ // skip '='
            while (i < n && input[i].isWhitespace()) i++
            if (i >= n) break

            val value = if (input[i] == '"' || input[i] == '\'') {
                val quote = input[i]
                i++
                val valStart = i
                while (i < n && input[i] != quote) i++
                val v = input.substring(valStart, i)
                if (i < n && input[i] == quote) i++
                v
            } else {
                val valStart = i
                while (i < n && !input[i].isWhitespace()) i++
                input.substring(valStart, i)
            }
            if (key.isNotEmpty()) {
                result[key] = value.trim()
            }
        }
        return result
    }
}
