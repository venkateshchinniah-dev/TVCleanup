package com.tplink.camviewer

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.tplink.camviewer.data.repository.CameraRepository
import com.tplink.camviewer.player.CameraPlayerManager
import com.tplink.camviewer.ui.PlayerScreen
import com.tplink.camviewer.ui.theme.CamViewerTheme

class MainActivity : ComponentActivity() {

    private lateinit var repository: CameraRepository
    private lateinit var playerManager: CameraPlayerManager

    private var isControlsVisibleHandler: (() -> Boolean)? = null
    private var toggleControlsHandler: (() -> Unit)? = null
    private var openSettingsHandler: (() -> Unit)? = null
    private var backHandler: (() -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen on while viewing live camera stream
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        repository = CameraRepository(this)
        playerManager = CameraPlayerManager(this)

        setContent {
            CamViewerTheme {
                PlayerScreen(
                    repository = repository,
                    playerManager = playerManager,
                    onBackPressed = { finish() },
                    setRemoteHandlers = { isVisible, toggle, settings, back ->
                        isControlsVisibleHandler = isVisible
                        toggleControlsHandler = toggle
                        openSettingsHandler = settings
                        backHandler = back
                    }
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val controlsActive = isControlsVisibleHandler?.invoke() == true

        when (keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (backHandler?.invoke() == true) {
                    return true
                }
            }

            KeyEvent.KEYCODE_MENU -> {
                openSettingsHandler?.invoke()
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                // If controls are hidden, pressing OK shows them
                // If controls are active, let Compose handle the button click
                if (!controlsActive) {
                    toggleControlsHandler?.invoke()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_UP -> {
                // If controls are hidden, pressing UP/DOWN shows them
                // If controls are active, let Compose navigate between buttons
                if (!controlsActive) {
                    toggleControlsHandler?.invoke()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                // If controls are hidden, switch to previous camera if available
                if (!controlsActive) {
                    val list = repository.cameras.value
                    if (list.size > 1) {
                        val currentId = repository.activeCameraId.value
                        val currentIndex = list.indexOfFirst { it.id == currentId }
                        val prevIndex = if (currentIndex > 0) currentIndex - 1 else list.size - 1
                        val prevCam = list[prevIndex]
                        repository.setActiveCameraId(prevCam.id)
                        playerManager.playCamera(prevCam)
                        return true
                    }
                }
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // If controls are hidden, switch to next camera if available
                if (!controlsActive) {
                    val list = repository.cameras.value
                    if (list.size > 1) {
                        val currentId = repository.activeCameraId.value
                        val currentIndex = list.indexOfFirst { it.id == currentId }
                        val nextIndex = if (currentIndex >= 0 && currentIndex < list.size - 1) currentIndex + 1 else 0
                        val nextCam = list[nextIndex]
                        repository.setActiveCameraId(nextCam.id)
                        playerManager.playCamera(nextCam)
                        return true
                    }
                }
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                playerManager.togglePlayPause()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        playerManager.resume()
    }

    override fun onPause() {
        super.onPause()
        playerManager.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        playerManager.release()
    }
}
