package com.tplink.camviewer.data.model

import java.util.UUID

enum class StreamQuality(val label: String) {
    MAIN("Main (HD)"),
    SUB("Substream (SD)")
}

enum class AspectRatioMode(val label: String) {
    FIT("Fit Screen (16:9)"),
    FILL("Fill Screen (Zoom)")
}

data class CameraConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Living Room (Tapo)",
    val ipAddress: String = "192.168.1.11",
    val rtspPort: Int = 554,
    val stream1Path: String = "/stream1",
    val stream2Path: String = "/stream2",
    val username: String = "",
    val password: String = "",
    val quality: StreamQuality = StreamQuality.SUB,
    val forceTcp: Boolean = true,
    val timeoutSeconds: Int = 10,
    val aspectRatio: AspectRatioMode = AspectRatioMode.FIT
) {
    fun cleanHost(): String {
        var host = ipAddress.trim()
        if (host.startsWith("rtsp://", ignoreCase = true)) {
            host = host.substring(7)
        } else if (host.startsWith("http://", ignoreCase = true)) {
            host = host.substring(7)
        }
        if (host.contains("@")) {
            host = host.substringAfterLast("@")
        }
        if (host.contains("/")) {
            host = host.substringBefore("/")
        }
        if (host.contains(":")) {
            host = host.substringBefore(":")
        }
        return host.trim()
    }

    fun cleanPort(): Int {
        var raw = ipAddress.trim()
        if (raw.startsWith("rtsp://", ignoreCase = true)) {
            raw = raw.substring(7)
        }
        if (raw.contains("@")) {
            raw = raw.substringAfterLast("@")
        }
        if (raw.contains(":")) {
            val afterColon = raw.substringAfter(":").substringBefore("/")
            afterColon.toIntOrNull()?.let { return it }
        }
        return if (rtspPort > 0) rtspPort else 554
    }

    fun cleanPath(targetQuality: StreamQuality = quality): String {
        val raw = if (targetQuality == StreamQuality.MAIN) stream1Path.trim() else stream2Path.trim()
        val path = if (raw.startsWith("/")) raw else "/$raw"
        return path
    }

    fun buildRtspUrl(targetQuality: StreamQuality = quality): String {
        val host = cleanHost()
        val port = cleanPort()
        val path = cleanPath(targetQuality)
        // If username contains '@', encode '@' as '%40' so URI authority parsing doesn't split on it!
        val user = username.trim().replace("@", "%40")
        val pass = password.trim()

        return if (user.isNotEmpty()) {
            "rtsp://$user:$pass@$host:$port$path"
        } else {
            "rtsp://$host:$port$path"
        }
    }

    fun getMaskedUrl(targetQuality: StreamQuality = quality): String {
        val host = cleanHost()
        val port = cleanPort()
        val path = cleanPath(targetQuality)
        val user = username.trim()
        val userPart = if (user.isNotEmpty()) "$user:••••••@" else ""
        return "rtsp://$userPart$host:$port$path"
    }
}
