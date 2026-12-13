package app.fader

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fader.service.FaderService
import app.fader.service.FaderTileService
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
                    onAddTile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ::addTile else null,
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

    /** Shows the system's own prompt for adding the tile; it says by itself when the tile was added. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun addTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, FaderTileService::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_stat_fader),
            mainExecutor,
        ) { result ->
            val message = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> return@requestAddTileService
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.tile_already_added
                // Some phones do not offer the prompt at all.
                else -> R.string.tile_add_failed
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }
}
