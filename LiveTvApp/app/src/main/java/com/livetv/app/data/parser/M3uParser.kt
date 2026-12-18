package com.livetv.app.data.parser

import com.livetv.app.data.model.Category
import com.livetv.app.data.model.Channel
import com.livetv.app.data.model.StreamType
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID
import java.util.regex.Pattern

object M3uParser {

    private val TVG_ID_REGEX = Pattern.compile("tvg-id=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE)
    private val TVG_NAME_REGEX = Pattern.compile("tvg-name=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE)
    private val TVG_LOGO_REGEX = Pattern.compile("tvg-logo=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE)
    private val GROUP_TITLE_REGEX = Pattern.compile("group-title=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE)

    fun parse(inputStream: InputStream): List<Channel> {
        val channels = mutableListOf<Channel>()
        val reader = BufferedReader(InputStreamReader(inputStream))
        var currentTvgId: String? = null
        var currentName: String? = null
        var currentLogo: String? = null
        var currentGroup: String? = null

        var line: String? = reader.readLine()
        while (line != null) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXTINF:", ignoreCase = true)) {
                // Parse attributes
                currentTvgId = extractAttribute(TVG_ID_REGEX, trimmed)
                currentLogo = extractAttribute(TVG_LOGO_REGEX, trimmed)
                currentGroup = extractAttribute(GROUP_TITLE_REGEX, trimmed)
                val tvgName = extractAttribute(TVG_NAME_REGEX, trimmed)

                // The display name is usually after the last comma
                val commaIndex = trimmed.lastIndexOf(',')
                currentName = if (commaIndex != -1 && commaIndex < trimmed.length - 1) {
                    trimmed.substring(commaIndex + 1).trim()
                } else {
                    tvgName ?: "Live Channel"
                }
            } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                // This is a stream URL line
                val streamUrl = trimmed
                val name = currentName ?: "Channel ${channels.size + 1}"
                val id = currentTvgId ?: UUID.nameUUIDFromBytes(streamUrl.toByteArray()).toString()
                val category = Category.fromGroupTitle(currentGroup, name).displayName

                val streamType = when {
                    streamUrl.contains(".mpd", ignoreCase = true) -> StreamType.DASH
                    streamUrl.contains(".mp4", ignoreCase = true) -> StreamType.PROGRESSIVE_MP4
                    else -> StreamType.HLS // Default live IPTV stream format
                }

                channels.add(
                    Channel(
                        id = id,
                        name = name,
                        streamUrl = streamUrl,
                        logoUrl = currentLogo,
                        category = category,
                        isFavorite = false,
                        streamType = streamType
                    )
                )

                // Reset temporary fields
                currentTvgId = null
                currentName = null
                currentLogo = null
                currentGroup = null
            }
            line = reader.readLine()
        }
        return channels
    }

    private fun extractAttribute(pattern: Pattern, line: String): String? {
        val matcher = pattern.matcher(line)
        return if (matcher.find()) {
            matcher.group(1)?.trim()
        } else {
            null
        }
    }
}
