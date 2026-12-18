package com.livetv.app.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.livetv.app.player.PlaybackState
import com.livetv.app.ui.components.BufferingOverlay
import com.livetv.app.ui.components.ErrorBanner
import com.livetv.app.ui.components.PlayerOverlay
import com.livetv.app.ui.viewmodel.MainViewModel

@OptIn(UnstableApi::class)
@Composable
fun LivePlayerScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val currentChannel by viewModel.currentPlayingChannel.collectAsState()
    val isOverlayVisible by viewModel.isOverlayVisible.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()

    val focusRequester = remember { FocusRequester() }

    // Remote Back Button Handler
    BackHandler {
        if (isOverlayVisible) {
            viewModel.setOverlayVisible(false)
        } else {
            viewModel.exitPlayerToDashboard()
        }
    }

    DisposableEffect(Unit) {
        focusRequester.requestFocus()
        onDispose { }
    }

    val channel = currentChannel ?: return

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    when (keyEvent.key) {
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (!isOverlayVisible) {
                                viewModel.setOverlayVisible(true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.DirectionDown -> {
                            if (!isOverlayVisible) {
                                viewModel.setOverlayVisible(true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.DirectionUp -> {
                            if (isOverlayVisible) {
                                viewModel.setOverlayVisible(false)
                                true
                            } else {
                                false
                            }
                        }
                        Key.DirectionLeft -> {
                            if (!isOverlayVisible) {
                                viewModel.prevChannel()
                                true
                            } else {
                                false
                            }
                        }
                        Key.DirectionRight -> {
                            if (!isOverlayVisible) {
                                viewModel.nextChannel()
                                true
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    ) {
        // Media3 ExoPlayer Surface View
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = false // Custom Compose UI controls instead of stock Android views
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    player = viewModel.playerManager.getPlayer()
                }
            },
            update = { playerView ->
                playerView.player = viewModel.playerManager.getPlayer()
            },
            modifier = Modifier.fillMaxSize()
        )

        // Buffering & Network Retry Spinner
        BufferingOverlay(playbackState = playbackState)

        // Error & Auto-Reconnect Dialog
        ErrorBanner(
            playbackState = playbackState,
            onRetry = { viewModel.retryPlayback() },
            onBack = { viewModel.exitPlayerToDashboard() }
        )

        // D-pad Navigation Controls Overlay
        PlayerOverlay(
            visible = isOverlayVisible,
            channel = channel,
            isPlaying = playbackState is PlaybackState.Playing,
            onTogglePlayPause = { viewModel.togglePlayPause() },
            onNextChannel = { viewModel.nextChannel() },
            onPrevChannel = { viewModel.prevChannel() },
            onToggleFavorite = { viewModel.toggleFavorite(channel) },
            onBackToDashboard = { viewModel.exitPlayerToDashboard() },
            onUserInteraction = { viewModel.toggleOverlay() }
        )
    }
}
