package com.livetv.app.data.model

data class Channel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String? = null,
    val category: String = "All",
    val isFavorite: Boolean = false,
    val streamType: StreamType = StreamType.HLS
)

enum class StreamType {
    HLS,
    DASH,
    PROGRESSIVE_MP4
}
