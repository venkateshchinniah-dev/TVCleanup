package com.tplink.camviewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tplink.camviewer.data.model.CameraConfig
import com.tplink.camviewer.player.PlayerState
import com.tplink.camviewer.ui.theme.AccentAmber
import com.tplink.camviewer.ui.theme.AccentCyan
import com.tplink.camviewer.ui.theme.AccentGreen
import com.tplink.camviewer.ui.theme.AccentRed
import com.tplink.camviewer.ui.theme.TextMuted
import com.tplink.camviewer.ui.theme.TextPrimary
import com.tplink.camviewer.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Modern, minimal floating status pill in the top-left of the screen.
 * Shows stream status, camera name, resolution, and current clock time.
 * Automatically fades away during normal playback so the video is 100% unobstructed.
 */
@Composable
fun StatusOverlay(
    camera: CameraConfig,
    playerState: PlayerState,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    var currentTime by remember {
        mutableStateOf(SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()))
    }

    LaunchedEffect(Unit) {
        while (true) {
            currentTime = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            delay(10000L)
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(250)),
        exit = fadeOut(animationSpec = tween(350)),
        modifier = modifier
    ) {
        val (statusColor, statusText) = when (playerState) {
            is PlayerState.Playing -> Pair(AccentGreen, "LIVE")
            is PlayerState.Connecting -> Pair(AccentCyan, "CONNECTING")
            is PlayerState.Buffering -> Pair(AccentAmber, "BUFFERING")
            is PlayerState.Error -> Pair(AccentRed, "OFFLINE")
            else -> Pair(TextMuted, "STANDBY")
        }

        val resText = when (playerState) {
            is PlayerState.Playing -> playerState.resolution.ifEmpty { "2K" }
            else -> ""
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xD90E1118))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Status dot indicator
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )

                Text(
                    text = statusText,
                    color = statusColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                )

                Text(
                    text = "•",
                    color = Color.White.copy(alpha = 0.25f),
                    fontSize = 12.sp
                )

                Text(
                    text = camera.name,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )

                if (resText.isNotEmpty()) {
                    Text(
                        text = "•",
                        color = Color.White.copy(alpha = 0.25f),
                        fontSize = 12.sp
                    )

                    Text(
                        text = resText,
                        color = AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = "•",
                    color = Color.White.copy(alpha = 0.25f),
                    fontSize = 12.sp
                )

                Text(
                    text = currentTime,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal
                )
            }
        }
    }
}
