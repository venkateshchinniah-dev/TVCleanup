package com.livetv.app

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.livetv.app.ui.screens.DashboardScreen
import com.livetv.app.ui.screens.LivePlayerScreen
import com.livetv.app.ui.theme.LiveTvTheme
import com.livetv.app.ui.theme.TvBackground
import com.livetv.app.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen awake while watching Live TV
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Immersive TV mode (hide status and navigation bars)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        setContent {
            LiveTvTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = TvBackground
                ) {
                    val isFullscreen by viewModel.isPlayerFullscreen.collectAsState()

                    Crossfade(
                        targetState = isFullscreen,
                        label = "screenTransition"
                    ) { fullscreen ->
                        if (fullscreen) {
                            LivePlayerScreen(viewModel = viewModel)
                        } else {
                            DashboardScreen(viewModel = viewModel)
                        }
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                viewModel.togglePlayPause()
                true
            }
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                viewModel.nextChannel()
                true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                viewModel.prevChannel()
                true
            }
            KeyEvent.KEYCODE_MENU -> {
                viewModel.toggleOverlay()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }
}
