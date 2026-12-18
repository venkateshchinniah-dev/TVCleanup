package com.livetv.app.data.parser

import com.livetv.app.data.model.Channel
import com.livetv.app.data.model.StreamType
import org.json.JSONArray
import java.util.UUID

object JsonPlaylistParser {

    fun parse(jsonString: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        try {
            val jsonArray = JSONArray(jsonString)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val streamUrl = obj.optString("url", obj.optString("streamUrl", ""))
                if (streamUrl.isBlank()) continue

                val name = obj.optString("name", "Channel ${i + 1}")
                val id = obj.optString("id", UUID.nameUUIDFromBytes(streamUrl.toByteArray()).toString())
                val logo = if (obj.has("logo")) {
                    obj.getString("logo")
                } else if (obj.has("logoUrl")) {
                    obj.getString("logoUrl")
                } else {
                    null
                }
                val category = obj.optString("category", "All Channels")

                val streamType = when {
                    streamUrl.contains(".mpd", ignoreCase = true) -> StreamType.DASH
                    streamUrl.contains(".mp4", ignoreCase = true) -> StreamType.PROGRESSIVE_MP4
                    else -> StreamType.HLS
                }

                channels.add(
                    Channel(
                        id = id,
                        name = name,
                        streamUrl = streamUrl,
                        logoUrl = logo,
                        category = category,
                        isFavorite = false,
                        streamType = streamType
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return channels
    }
}
