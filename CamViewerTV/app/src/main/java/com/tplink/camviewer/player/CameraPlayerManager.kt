package com.tplink.camviewer.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.tplink.camviewer.data.model.CameraConfig
import com.tplink.camviewer.data.model.StreamQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class PlayerState {
    object Idle : PlayerState()
    data class Connecting(val cameraName: String, val attempt: Int = 1) : PlayerState()
    object Buffering : PlayerState()
    data class Playing(val resolution: String = "", val fps: Float = 0f) : PlayerState()
    data class Error(val message: String, val isAuthError: Boolean = false, val retryInSeconds: Int = 0) : PlayerState()
}

@OptIn(UnstableApi::class)
class CameraPlayerManager(private val context: Context) {

    private val TAG = "CamViewer"
    private var exoPlayer: ExoPlayer? = null
    private var currentConfig: CameraConfig? = null
    private var currentQuality: StreamQuality = StreamQuality.MAIN
    private var authProxy: RtspAuthProxy? = null

    private val _playerState = MutableStateFlow<PlayerState>(PlayerState.Idle)
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.Main)
    private var reconnectJob: Job? = null
    private var retryCount = 0

    val player: ExoPlayer
        get() {
            if (exoPlayer == null) {
                initPlayer()
            }
            return exoPlayer!!
        }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_IDLE -> {
                    // Handled via onPlayerError or disconnect
                }
                Player.STATE_BUFFERING -> {
                    _playerState.value = PlayerState.Buffering
                }
                Player.STATE_READY -> {
                    retryCount = 0
                    reconnectJob?.cancel()
                    val videoSize = exoPlayer?.videoSize
                    val resStr = if (videoSize != null && videoSize.width > 0) {
                        "${videoSize.width}x${videoSize.height}"
                    } else {
                        if (currentQuality == StreamQuality.MAIN) "HD Stream" else "SD Stream"
                    }
                    Log.i(TAG, "RTSP playback READY: $resStr")
                    _playerState.value = PlayerState.Playing(resolution = resStr)
                }
                Player.STATE_ENDED -> {
                    scheduleReconnect("Stream disconnected from camera")
                }
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && _playerState.value is PlayerState.Playing) {
                _playerState.value = PlayerState.Playing(
                    resolution = "${videoSize.width}x${videoSize.height}"
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val errorChain = buildString {
                var curr: Throwable? = error
                while (curr != null) {
                    append(curr.javaClass.simpleName).append(": ").append(curr.message).append(" | ")
                    curr = curr.cause
                }
            }
            Log.e(TAG, "Playback error received: $errorChain")

            val isAuth = errorChain.contains("401") ||
                    errorChain.contains("Unauthorized", ignoreCase = true) ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

            val isDecoderError = errorChain.contains("DecoderInitializationException", ignoreCase = true) ||
                    errorChain.contains("NO_EXCEEDS_CAPABILITIES", ignoreCase = true) ||
                    errorChain.contains("MediaCodecVideoRenderer", ignoreCase = true)

            if (isDecoderError && currentQuality == StreamQuality.MAIN) {
                Log.w(TAG, "Hardware decoder exceeded capabilities on HD (2304x1296). Automatically switching to Substream (SD)...")
                val cfg = currentConfig
                if (cfg != null) {
                    playCamera(cfg, StreamQuality.SUB)
                    return
                }
            }

            val isUnknownHost = errorChain.contains("UnknownHostException", ignoreCase = true)
            val isConnRefused = errorChain.contains("ECONNREFUSED", ignoreCase = true) ||
                    errorChain.contains("ConnectException", ignoreCase = true)
            val isTimeout = errorChain.contains("ETIMEDOUT", ignoreCase = true) ||
                    errorChain.contains("SocketTimeoutException", ignoreCase = true)

            val host = currentConfig?.cleanHost() ?: ""
            val port = currentConfig?.cleanPort() ?: 554

            val userFriendlyMsg = when {
                isAuth -> "Authentication failed (401 Unauthorized).\nPlease check your Tapo Camera Account username & password in Settings."
                isUnknownHost -> "Cannot reach camera host '$host'.\nPlease verify camera IP address on local network."
                isConnRefused -> "Connection refused at $host:$port.\nCheck if camera is powered on and RTSP port is 554."
                isTimeout -> "Connection timed out connecting to $host:$port."
                else -> "Stream interrupted: ${error.message ?: "Network error"}"
            }

            if (isAuth) {
                reconnectJob?.cancel()
                _playerState.value = PlayerState.Error(userFriendlyMsg, isAuthError = true, retryInSeconds = 0)
            } else {
                scheduleReconnect(userFriendlyMsg)
            }
        }
    }

    private fun initPlayer() {
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)

        exoPlayer = ExoPlayer.Builder(context, renderersFactory).build().apply {
            addListener(playerListener)
            playWhenReady = true
        }
    }

    fun playCamera(config: CameraConfig, quality: StreamQuality = config.quality) {
        reconnectJob?.cancel()
        authProxy?.stop()
        authProxy = null

        currentConfig = config
        currentQuality = quality

        val p = player
        p.stop()
        p.clearMediaItems()

        _playerState.value = PlayerState.Connecting(config.name, attempt = retryCount + 1)

        val uri: Uri = if (config.username.contains("@")) {
            val proxy = RtspAuthProxy(
                targetHost = config.cleanHost(),
                targetPort = config.cleanPort(),
                username = config.username.trim(),
                password = config.password.trim()
            )
            val localPort = proxy.start()
            authProxy = proxy
            val path = config.cleanPath(quality)
            Log.i(TAG, "Username contains '@' (${config.username}). Using local RtspAuthProxy on port $localPort")
            Uri.parse("rtsp://127.0.0.1:$localPort$path")
        } else {
            val rtspUrl = config.buildRtspUrl(quality)
            Log.i(TAG, "Starting RTSP with masked URL: ${config.getMaskedUrl(quality)}")
            Uri.parse(rtspUrl)
        }

        val mediaSourceFactory = RtspMediaSource.Factory()
            .setForceUseRtpTcp(config.forceTcp)
            .setTimeoutMs(config.timeoutSeconds * 1000L)

        val mediaItem = MediaItem.fromUri(uri)
        val mediaSource = mediaSourceFactory.createMediaSource(mediaItem)

        p.setMediaSource(mediaSource)
        p.prepare()
        p.playWhenReady = true
    }

    fun reconnect() {
        val cfg = currentConfig ?: return
        retryCount = 0
        reconnectJob?.cancel()
        authProxy?.stop()
        authProxy = null
        playCamera(cfg, currentQuality)
    }

    fun switchQuality(quality: StreamQuality) {
        val cfg = currentConfig ?: return
        if (currentQuality != quality) {
            currentQuality = quality
            playCamera(cfg, quality)
        }
    }

    fun toggleMute() {
        val newMute = !_isMuted.value
        _isMuted.value = newMute
        exoPlayer?.volume = if (newMute) 0f else 1f
    }

    fun togglePlayPause() {
        val p = exoPlayer ?: return
        p.playWhenReady = !p.playWhenReady
    }

    private fun scheduleReconnect(reason: String) {
        reconnectJob?.cancel()
        retryCount++
        val delaySec = when {
            retryCount <= 2 -> 2
            retryCount <= 4 -> 4
            else -> 8
        }

        reconnectJob = scope.launch {
            for (sec in delaySec downTo 1) {
                _playerState.value = PlayerState.Error(
                    message = reason,
                    isAuthError = false,
                    retryInSeconds = sec
                )
                delay(1000L)
            }
            currentConfig?.let { playCamera(it, currentQuality) }
        }
    }

    fun pause() {
        exoPlayer?.playWhenReady = false
    }

    fun resume() {
        exoPlayer?.playWhenReady = true
    }

    fun release() {
        reconnectJob?.cancel()
        authProxy?.stop()
        authProxy = null
        exoPlayer?.let {
            it.removeListener(playerListener)
            it.stop()
            it.release()
        }
        exoPlayer = null
        _playerState.value = PlayerState.Idle
    }
}
