package com.tplink.camviewer.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.tplink.camviewer.data.model.AspectRatioMode
import com.tplink.camviewer.data.model.CameraConfig
import com.tplink.camviewer.data.model.StreamQuality
import com.tplink.camviewer.data.repository.CameraRepository
import com.tplink.camviewer.player.CameraPlayerManager
import com.tplink.camviewer.player.PlayerState
import com.tplink.camviewer.ui.components.CameraListDialog
import com.tplink.camviewer.ui.components.ControlsOverlay
import com.tplink.camviewer.ui.components.SettingsDialog
import com.tplink.camviewer.ui.components.StatusOverlay
import com.tplink.camviewer.ui.components.TvButton
import com.tplink.camviewer.ui.theme.AccentCyan
import com.tplink.camviewer.ui.theme.AccentRed
import com.tplink.camviewer.ui.theme.SurfaceDark
import com.tplink.camviewer.ui.theme.TextPrimary
import com.tplink.camviewer.ui.theme.TextSecondary
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    repository: CameraRepository,
    playerManager: CameraPlayerManager,
    onBackPressed: () -> Unit,
    setRemoteHandlers: (
        isControlsVisible: () -> Boolean,
        onToggleControls: () -> Unit,
        onOpenSettings: () -> Unit,
        onBack: () -> Boolean
    ) -> Unit = { _, _, _, _ -> }
) {
    val cameras by repository.cameras.collectAsState()
    val activeCameraId by repository.activeCameraId.collectAsState()
    val activeCamera = remember(cameras, activeCameraId) {
        cameras.firstOrNull { it.id == activeCameraId } ?: cameras.firstOrNull()
    }

    val playerState by playerManager.playerState.collectAsState()
    val isMuted by playerManager.isMuted.collectAsState()

    // Controls start HIDDEN for clean, edge-to-edge viewing
    var controlsVisible by remember { mutableStateOf(false) }
    var statusVisible by remember { mutableStateOf(true) }
    var lastInteractionTime by remember { mutableStateOf(System.currentTimeMillis()) }

    var showSettingsDialog by remember { mutableStateOf(false) }
    var editingCamera by remember { mutableStateOf<CameraConfig?>(null) }
    var showCameraListDialog by remember { mutableStateOf(false) }

    var currentQuality by remember(activeCamera) {
        mutableStateOf(activeCamera?.quality ?: StreamQuality.MAIN)
    }
    var currentAspect by remember(activeCamera) {
        mutableStateOf(activeCamera?.aspectRatio ?: AspectRatioMode.FIT)
    }

    fun toggleControls() {
        controlsVisible = !controlsVisible
        if (controlsVisible) {
            statusVisible = true
            lastInteractionTime = System.currentTimeMillis()
        }
    }

    fun openSettings() {
        editingCamera = activeCamera
        showSettingsDialog = true
        controlsVisible = false
    }

    fun handleBack(): Boolean {
        if (showSettingsDialog) {
            showSettingsDialog = false
            editingCamera = null
            return true
        }
        if (showCameraListDialog) {
            showCameraListDialog = false
            return true
        }
        if (controlsVisible) {
            controlsVisible = false
            return true
        }
        return false
    }

    // Register remote handlers with MainActivity
    LaunchedEffect(controlsVisible, showSettingsDialog, showCameraListDialog) {
        setRemoteHandlers(
            { controlsVisible || showSettingsDialog || showCameraListDialog },
            { toggleControls() },
            { openSettings() },
            { handleBack() }
        )
    }

    // Auto-hide status pill 3.5 seconds after stream starts playing
    LaunchedEffect(playerState) {
        if (playerState is PlayerState.Playing) {
            controlsVisible = false
            statusVisible = true
            delay(3500L)
            statusVisible = false
        } else {
            statusVisible = true
        }
    }

    // Auto-hide bottom controls after 4.5 seconds of inactivity
    LaunchedEffect(controlsVisible, lastInteractionTime) {
        if (controlsVisible && !showSettingsDialog && !showCameraListDialog) {
            delay(4500L)
            controlsVisible = false
            if (playerState is PlayerState.Playing) {
                statusVisible = false
            }
        }
    }

    // Play active camera on launch or when active camera changes
    LaunchedEffect(activeCamera?.id) {
        activeCamera?.let { cam ->
            playerManager.playCamera(cam, currentQuality)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Fullscreen Video Player View
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = false
                    resizeMode = if (currentAspect == AspectRatioMode.FIT) {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    }
                    player = playerManager.player
                }
            },
            update = { playerView ->
                playerView.resizeMode = if (currentAspect == AspectRatioMode.FIT) {
                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                } else {
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
                playerView.player = playerManager.player
            },
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    toggleControls()
                }
        )

        // Slim Modern Status Pill (Top Left)
        if (activeCamera != null) {
            StatusOverlay(
                camera = activeCamera,
                playerState = playerState,
                visible = statusVisible || controlsVisible || playerState !is PlayerState.Playing,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 24.dp, start = 32.dp)
            )
        }

        // Connecting / Buffering Indicator (Center)
        AnimatedVisibility(
            visible = playerState is PlayerState.Connecting || playerState is PlayerState.Buffering,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(SurfaceDark.copy(alpha = 0.90f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 32.dp, vertical = 22.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(42.dp),
                        strokeWidth = 3.dp,
                        color = AccentCyan
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    val loadingMsg = when (val s = playerState) {
                        is PlayerState.Connecting -> "Connecting to ${s.cameraName}…"
                        is PlayerState.Buffering -> "Buffering live stream…"
                        else -> "Loading…"
                    }

                    Text(
                        text = loadingMsg,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Error & Reconnect Dialog (Center)
        AnimatedVisibility(
            visible = playerState is PlayerState.Error,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            val err = playerState as? PlayerState.Error
            if (err != null) {
                Box(
                    modifier = Modifier
                        .width(500.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(SurfaceDark.copy(alpha = 0.96f))
                        .border(1.dp, AccentRed.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                        .padding(28.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = null,
                            tint = AccentRed,
                            modifier = Modifier.size(44.dp)
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "Camera Unavailable",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = err.message,
                            color = TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )

                        if (err.retryInSeconds > 0) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Auto-reconnecting in ${err.retryInSeconds}s…",
                                color = AccentCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (!err.isAuthError) {
                                TvButton(
                                    text = "Retry Now",
                                    icon = Icons.Default.Refresh,
                                    isPrimary = true,
                                    onClick = { playerManager.reconnect() }
                                )
                            }

                            TvButton(
                                text = "Settings",
                                icon = Icons.Default.Settings,
                                isPrimary = err.isAuthError,
                                onClick = {
                                    openSettings()
                                }
                            )

                            if (err.isAuthError) {
                                TvButton(
                                    text = "Retry",
                                    icon = Icons.Default.Refresh,
                                    onClick = { playerManager.reconnect() }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Modern Floating Bottom Quick Action Bar
        ControlsOverlay(
            visible = controlsVisible,
            currentQuality = currentQuality,
            aspectRatio = currentAspect,
            isMuted = isMuted,
            onToggleQuality = {
                val nextQuality = if (currentQuality == StreamQuality.MAIN) StreamQuality.SUB else StreamQuality.MAIN
                currentQuality = nextQuality
                playerManager.switchQuality(nextQuality)
                lastInteractionTime = System.currentTimeMillis()
            },
            onToggleAspectRatio = {
                currentAspect = if (currentAspect == AspectRatioMode.FIT) AspectRatioMode.FILL else AspectRatioMode.FIT
                lastInteractionTime = System.currentTimeMillis()
            },
            onToggleMute = {
                playerManager.toggleMute()
                lastInteractionTime = System.currentTimeMillis()
            },
            onOpenCameras = {
                showCameraListDialog = true
                controlsVisible = false
            },
            onOpenSettings = {
                openSettings()
            },
            onReconnect = {
                playerManager.reconnect()
                lastInteractionTime = System.currentTimeMillis()
            },
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // Settings Dialog
        if (showSettingsDialog && editingCamera != null) {
            SettingsDialog(
                camera = editingCamera!!,
                onSave = { updated ->
                    repository.saveCamera(updated)
                    if (activeCamera?.id == updated.id) {
                        playerManager.playCamera(updated, currentQuality)
                    }
                    showSettingsDialog = false
                    editingCamera = null
                },
                onDismiss = {
                    showSettingsDialog = false
                    editingCamera = null
                }
            )
        }

        // Camera Switcher Dialog
        if (showCameraListDialog) {
            CameraListDialog(
                cameras = cameras,
                activeCameraId = activeCameraId,
                onSelectCamera = { cam ->
                    repository.setActiveCameraId(cam.id)
                    playerManager.playCamera(cam, currentQuality)
                    showCameraListDialog = false
                },
                onAddNewCamera = {
                    editingCamera = CameraConfig(
                        name = "New Camera",
                        ipAddress = "192.168.1.11",
                        rtspPort = 554,
                        stream1Path = "/stream1",
                        stream2Path = "/stream2",
                        forceTcp = true
                    )
                    showCameraListDialog = false
                    showSettingsDialog = true
                },
                onEditCamera = { cam ->
                    editingCamera = cam
                    showCameraListDialog = false
                    showSettingsDialog = true
                },
                onDeleteCamera = { cam ->
                    repository.deleteCamera(cam.id)
                },
                onDismiss = {
                    showCameraListDialog = false
                }
            )
        }
    }
}
