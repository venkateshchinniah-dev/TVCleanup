package com.livetv.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.livetv.app.player.PlaybackState
import com.livetv.app.ui.theme.TvFocusRing
import com.livetv.app.ui.theme.TvTextPrimary
import com.livetv.app.ui.theme.TvTextSecondary

@Composable
fun BufferingOverlay(
    playbackState: PlaybackState,
    modifier: Modifier = Modifier
) {
    if (playbackState !is PlaybackState.Buffering && playbackState !is PlaybackState.Retrying) {
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .background(Color(0xFF141622), RoundedCornerShape(16.dp))
                .padding(24.dp)
        ) {
            CircularProgressIndicator(
                color = TvFocusRing,
                strokeWidth = 3.dp,
                modifier = Modifier.size(48.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            val message = when (playbackState) {
                is PlaybackState.Retrying -> "Reconnecting Stream (Attempt ${playbackState.attempt}/${playbackState.maxAttempts})..."
                else -> "Buffering Live Stream..."
            }

            Text(
                text = message,
                color = TvTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Optimizing for TV playback",
                color = TvTextSecondary,
                fontSize = 12.sp
            )
        }
    }
}
