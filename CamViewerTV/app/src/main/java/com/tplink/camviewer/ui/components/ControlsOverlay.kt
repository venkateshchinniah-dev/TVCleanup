package com.tplink.camviewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Hd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tplink.camviewer.data.model.AspectRatioMode
import com.tplink.camviewer.data.model.StreamQuality
import com.tplink.camviewer.ui.theme.TextMuted
import kotlinx.coroutines.delay

/**
 * Modern TV Quick Action Bar.
 * Hidden by default; smoothly slides in from the bottom when user presses OK/Up/Down on remote.
 * Provides D-pad navigation across Quality, Aspect, Audio, Cameras, and Settings.
 */
@Composable
fun ControlsOverlay(
    visible: Boolean,
    currentQuality: StreamQuality,
    aspectRatio: AspectRatioMode,
    isMuted: Boolean,
    onToggleQuality: () -> Unit,
    onToggleAspectRatio: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenCameras: () -> Unit,
    onOpenSettings: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val firstButtonFocus = remember { FocusRequester() }

    LaunchedEffect(visible) {
        if (visible) {
            delay(120L)
            try {
                firstButtonFocus.requestFocus()
            } catch (e: Exception) {
                // Focus request fallback
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            initialOffsetY = { it },
            animationSpec = tween(300)
        ) + fadeIn(animationSpec = tween(200)),
        exit = slideOutVertically(
            targetOffsetY = { it },
            animationSpec = tween(250)
        ) + fadeOut(animationSpec = tween(150)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xB3000000), Color(0xEB000000))
                    )
                )
                .padding(bottom = 28.dp, top = 40.dp, start = 40.dp, end = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xD9121622))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Quality
                        TvButton(
                            text = if (currentQuality == StreamQuality.MAIN) "Quality: HD" else "Quality: SD",
                            icon = Icons.Default.Hd,
                            onClick = onToggleQuality,
                            modifier = Modifier.focusRequester(firstButtonFocus)
                        )

                        // Aspect Ratio
                        TvButton(
                            text = if (aspectRatio == AspectRatioMode.FIT) "Fit (16:9)" else "Fill (Zoom)",
                            icon = Icons.Default.AspectRatio,
                            onClick = onToggleAspectRatio
                        )

                        // Audio
                        TvButton(
                            text = if (isMuted) "Audio: Mute" else "Audio: On",
                            icon = if (isMuted) Icons.Default.VolumeMute else Icons.Default.VolumeUp,
                            onClick = onToggleMute
                        )

                        // Camera list
                        TvButton(
                            text = "Cameras",
                            icon = Icons.Default.Videocam,
                            onClick = onOpenCameras
                        )

                        // Settings
                        TvButton(
                            text = "Settings",
                            icon = Icons.Default.Settings,
                            onClick = onOpenSettings
                        )

                        // Reconnect
                        TvButton(
                            text = "Reconnect",
                            icon = Icons.Default.Refresh,
                            onClick = onReconnect
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Press OK or Back to hide controls • Press Menu for camera settings",
                    color = TextMuted,
                    fontSize = 11.sp
                )
            }
        }
    }
}
