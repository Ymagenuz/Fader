package app.fader

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fader.service.FaderService
import app.fader.ui.FaderScreen
import app.fader.ui.FaderTheme

class MainActivity : ComponentActivity() {

    private val controller by lazy { fader }

    // The result doesn't matter: without the permission Fader still runs, just without its notification.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The hardware volume buttons are left entirely to the system. This only makes sure
        // they act on media volume while Fader is on screen, even when nothing is playing.
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            FaderTheme {
                val state by controller.state.collectAsStateWithLifecycle()
                FaderScreen(
                    state = state,
                    onEnabledChange = ::setEnabled,
                    onPositionChange = controller::setPosition,
                    onNudge = controller::nudge,
                    onSystemVolumeChange = controller::setSystemVolume,
                    onBluetoothOnlyChange = controller::setBluetoothOnly,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        controller.refresh()
        // Covers a start the system refused while the app was in the background (e.g. after boot).
        if (controller.state.value.enabled) FaderService.start(this)
    }

    private fun setEnabled(on: Boolean) {
        controller.setEnabled(on)
        if (on &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
