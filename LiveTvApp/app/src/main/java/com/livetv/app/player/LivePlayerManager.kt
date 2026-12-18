package com.livetv.app.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.livetv.app.data.model.Channel
import com.livetv.app.data.model.StreamType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class LivePlayerManager(private val context: Context) {

    private var exoPlayer: ExoPlayer? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var retryJob: Job? = null

    private var currentChannel: Channel? = null
    private var retryCount = 0
    private val maxRetries = 3

    private val _playbackState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
        .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
        .setConnectTimeoutMs(10000)
        .setReadTimeoutMs(15000)
        .setAllowCrossProtocolRedirects(true)


    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> {
                    if (_playbackState.value !is PlaybackState.Retrying) {
                        _playbackState.value = PlaybackState.Buffering
                    }
                }
                Player.STATE_READY -> {
                    retryCount = 0
                    _playbackState.value = if (exoPlayer?.isPlaying == true) {
                        PlaybackState.Playing
                    } else {
                        PlaybackState.Paused
                    }
                }
                Player.STATE_ENDED -> {
                    // Live streams should not end normally; treat as buffer/reconnect
                    handlePlaybackFailure("Stream ended unexpectedly")
                }
                Player.STATE_IDLE -> {
                    // Handled via onPlayerError
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (exoPlayer?.playbackState == Player.STATE_READY) {
                _playbackState.value = if (isPlaying) PlaybackState.Playing else PlaybackState.Paused
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val errorMessage = error.message ?: "Playback error encountered"
            handlePlaybackFailure(errorMessage)
        }
    }

    init {
        initPlayer()
    }

    private fun initPlayer() {
        if (exoPlayer != null) return

        // Tuned buffer control for low-latency live TV playback
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                2000,  // minBufferMs (fast start)
                15000, // maxBufferMs
                1000,  // bufferForPlaybackMs
                2000   // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        exoPlayer = ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
            .apply {
                playWhenReady = true
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                addListener(playerListener)
            }
    }

    fun getPlayer(): ExoPlayer {
        if (exoPlayer == null) {
            initPlayer()
        }
        return exoPlayer!!
    }

    fun playChannel(channel: Channel) {
        retryJob?.cancel()
        retryCount = 0
        currentChannel = channel

        val player = getPlayer()
        player.stop()
        player.clearMediaItems()

        _playbackState.value = PlaybackState.Buffering

        val mediaSource = createMediaSource(channel)
        player.setMediaSource(mediaSource)
        player.prepare()
        player.play()
    }

    private fun createMediaSource(channel: Channel): MediaSource {
        val mediaItem = MediaItem.fromUri(channel.streamUrl)
        return when (channel.streamType) {
            StreamType.HLS -> {
                HlsMediaSource.Factory(httpDataSourceFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(mediaItem)
            }
            StreamType.DASH -> {
                DashMediaSource.Factory(httpDataSourceFactory)
                    .createMediaSource(mediaItem)
            }
            StreamType.PROGRESSIVE_MP4 -> {
                ProgressiveMediaSource.Factory(httpDataSourceFactory)
                    .createMediaSource(mediaItem)
            }
        }
    }


    private fun handlePlaybackFailure(errorMsg: String) {
        if (retryCount < maxRetries) {
            retryCount++
            _playbackState.value = PlaybackState.Retrying(retryCount, maxRetries)
            retryJob?.cancel()
            retryJob = scope.launch {
                val backoffMs = (1000L * (1 shl (retryCount - 1))).coerceAtMost(5000L)
                delay(backoffMs)
                currentChannel?.let {
                    playChannel(it)
                }
            }
        } else {
            _playbackState.value = PlaybackState.Error("$errorMsg. Press OK to retry.")
        }
    }

    fun retryCurrentChannel() {
        retryCount = 0
        currentChannel?.let { playChannel(it) }
    }

    fun togglePlayPause() {
        exoPlayer?.let {
            if (it.isPlaying) {
                it.pause()
            } else {
                it.play()
            }
        }
    }

    fun stop() {
        retryJob?.cancel()
        exoPlayer?.stop()
        _playbackState.value = PlaybackState.Idle
    }

    fun release() {
        retryJob?.cancel()
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
        _playbackState.value = PlaybackState.Idle
    }
}
